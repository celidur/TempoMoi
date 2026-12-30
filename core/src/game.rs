//! Mode jeu facultatif : chaque tâche faite rapporte des points et frappe le boss du jour.
//!
//! Tout gain ou dépense est une ligne de `game_points`. Le solde est leur somme :
//! annuler revient à retirer la ligne.

use jiff::{Timestamp, civil::Date, tz::TimeZone};
use rusqlite::{Connection, OptionalExtension, params, types::FromSql};

use crate::{
    Error, Result, Store,
    reminders::clock,
    store::{changed, new_id, now, required},
};

const TASK_POINTS: i64 = 10;
const BOSS_POINTS: i64 = 40;
const STUDY_BONUS: i64 = 40;
const STUDY_TASKS: u32 = 2;
/// Points mangés par le boss pour chaque tâche manquante.
const BITE_POINTS: i64 = 15;
/// Après une longue absence, seuls les derniers jours coûtent des points.
const MAX_BITES: i64 = 3;
const MAX_GOAL: u32 = 20;
const MAX_COST: u32 = 9999;
const EXAMPLES: [(&str, u32); 3] =
    [("Pause café de 15 minutes", 30), ("Un épisode de série", 60), ("Soirée jeu vidéo", 150)];

/// Ce que l'utilisateur a choisi dans les réglages. Tout est désactivé tant que `enabled` est faux.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct GameSettings {
    pub enabled: bool,
    pub boss: bool,
    /// Le boss mange des points les jours où il n'est pas battu.
    pub losses: bool,
    pub rewards: bool,
    /// Propose les grosses journées d'étude.
    pub study: bool,
    /// Tâches à faire pour battre le boss, de 1 à 20.
    pub goal: u32,
}

/// La partie en cours.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Game {
    pub settings: GameSettings,
    pub points: u32,
    pub done_today: u32,
    pub goal_today: u32,
    /// Le boss change chaque jour de la semaine : de 1 (lundi) à 7 (dimanche).
    pub boss: u8,
    pub defeated: bool,
    /// Points que le boss mangera si la journée s'arrête maintenant.
    pub threat: u32,
    pub study_today: bool,
    /// Une grosse journée d'étude empêche de prendre une récompense avant l'objectif.
    pub rewards_locked: bool,
    /// Points mangés que l'utilisateur n'a pas encore vus.
    pub bite: Option<Bite>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Bite {
    pub days: u32,
    pub points: u32,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Reward {
    pub id: String,
    pub name: String,
    pub cost: u32,
}

impl Store {
    pub fn game_settings(&self) -> Result<GameSettings> {
        let flag = |key, default| Ok::<_, Error>(self.setting::<bool>(key)?.unwrap_or(default));
        Ok(GameSettings {
            enabled: flag("game_enabled", false)?,
            boss: flag("game_boss", true)?,
            losses: flag("game_losses", true)?,
            rewards: flag("game_rewards", true)?,
            study: flag("game_study", true)?,
            goal: self.setting("game_goal")?.unwrap_or(3),
        })
    }

    pub fn set_game_settings(&mut self, settings: GameSettings, time_zone: &str, now_millis: i64) -> Result<()> {
        if !(1..=MAX_GOAL).contains(&settings.goal) {
            return Err(Error::InvalidGame);
        }
        // Les jours passés se jouent avec les règles d'avant.
        self.settle(time_zone, now_millis)?;
        let (tz, now) = clock(time_zone, now_millis)?;
        let today = self.day(&tz, now)?.start.date();
        let starting = settings.enabled && !self.game_settings()?.enabled;

        let tx = self.conn.transaction()?;
        for (key, value) in [
            ("game_enabled", settings.enabled),
            ("game_boss", settings.boss),
            ("game_losses", settings.losses),
            ("game_rewards", settings.rewards),
            ("game_study", settings.study),
        ] {
            put(&tx, key, value)?;
        }
        put(&tx, "game_goal", settings.goal)?;
        if starting {
            // Ni les jours sans jeu ni la journée entamée ne coûtent de points.
            let yesterday = today.yesterday().map_err(|_| Error::InvalidReminder)?;
            put(&tx, "game_settled", yesterday.to_string())?;
            put(&tx, "game_started", today.to_string())?;
            let empty: bool = tx.query_row("SELECT NOT EXISTS (SELECT 1 FROM rewards)", [], |r| r.get(0))?;
            if empty {
                for (name, cost) in EXAMPLES {
                    insert_reward(&tx, name, cost)?;
                }
            }
        }
        tx.commit()?;
        self.settle(time_zone, now_millis)
    }

    /// Termine les jours passés, puis renvoie la partie. Appeler `reset_routines` avant.
    pub fn game(&mut self, time_zone: &str, now_millis: i64) -> Result<Game> {
        self.settle(time_zone, now_millis)?;
        let settings = self.game_settings()?;
        let (tz, now) = clock(time_zone, now_millis)?;
        let today = self.day(&tz, now)?.start.date();
        let study_today = self.is_study_day(&settings, today)?;
        let goal_today = goal(&settings, study_today);
        let done_today = self.tasks_done(&tz, today)?;
        let defeated = done_today >= goal_today || self.won(today)?;
        let points = self.balance()?.max(0);
        let threat = if settings.enabled && settings.boss && settings.losses && !defeated {
            (i64::from(goal_today - done_today) * BITE_POINTS).min(points)
        } else {
            0
        };
        Ok(Game {
            settings,
            points: points as u32,
            done_today,
            goal_today,
            boss: today.weekday().to_monday_one_offset() as u8,
            defeated,
            threat: threat as u32,
            study_today,
            rewards_locked: study_today && !defeated,
            bite: self.unseen_bite()?,
        })
    }

    /// L'utilisateur a vu les points perdus.
    pub fn dismiss_bite(&mut self) -> Result<()> {
        self.conn.execute(
            "INSERT INTO settings (key, value)
             SELECT 'game_bite_seen', MAX(source) FROM game_points WHERE kind = 'bite' HAVING COUNT(*) > 0
             ON CONFLICT (key) DO UPDATE SET value = excluded.value",
            [],
        )?;
        Ok(())
    }

    /// Fait d'aujourd'hui une grosse journée d'étude, jusqu'à la remise à zéro. Impossible une fois l'objectif atteint.
    pub fn start_study_day(&mut self, time_zone: &str, now_millis: i64) -> Result<()> {
        let game = self.game(time_zone, now_millis)?;
        if !game.settings.enabled || !game.settings.study || game.defeated {
            return Err(Error::InvalidGame);
        }
        let (tz, now) = clock(time_zone, now_millis)?;
        let today = self.day(&tz, now)?.start.date();
        put(&self.conn, "game_study_day", today.to_string())
    }

    /// Si la liste compte en entier dans le jeu. Sinon, une liste simple ne compte que ses éléments avec rappel,
    /// et une routine ne compte pas.
    pub fn list_in_game(&self, list_id: &str) -> Result<bool> {
        self.summary(list_id)?;
        Ok(self.conn.query_row(
            "SELECT COALESCE(in_game, kind = 'routine') FROM lists WHERE id = ?1",
            [list_id],
            |r| r.get(0),
        )?)
    }

    pub fn set_list_in_game(&mut self, list_id: &str, in_game: bool) -> Result<()> {
        changed(self.conn.execute(
            "UPDATE lists SET in_game = ?2, updated_at = ?3 WHERE id = ?1 AND deleted_at IS NULL",
            params![list_id, in_game, now()],
        )?)
    }

    // Récompenses

    /// De la moins chère à la plus chère.
    pub fn rewards(&self) -> Result<Vec<Reward>> {
        let mut stmt = self
            .conn
            .prepare_cached("SELECT id, name, cost FROM rewards WHERE deleted_at IS NULL ORDER BY cost, id")?;
        let rewards = stmt
            .query_map([], |r| Ok(Reward { id: r.get(0)?, name: r.get(1)?, cost: r.get(2)? }))?
            .collect::<rusqlite::Result<_>>()?;
        Ok(rewards)
    }

    pub fn add_reward(&mut self, name: &str, cost: u32) -> Result<Reward> {
        let name = required(name)?;
        let id = insert_reward(&self.conn, name, valid_cost(cost)?)?;
        Ok(Reward { id, name: name.into(), cost })
    }

    pub fn update_reward(&mut self, id: &str, name: &str, cost: u32) -> Result<()> {
        changed(self.conn.execute(
            "UPDATE rewards SET name = ?2, cost = ?3, updated_at = ?4 WHERE id = ?1 AND deleted_at IS NULL",
            params![id, required(name)?, valid_cost(cost)?, now()],
        )?)
    }

    pub fn delete_reward(&mut self, id: &str) -> Result<()> {
        self.set_deleted("rewards", id, true)
    }

    pub fn restore_reward(&mut self, id: &str) -> Result<()> {
        self.set_deleted("rewards", id, false)
    }

    /// Dépense les points et renvoie l'identifiant de l'achat, pour pouvoir annuler.
    pub fn buy_reward(&mut self, id: &str, time_zone: &str, now_millis: i64) -> Result<String> {
        let reward = self.rewards()?.into_iter().find(|r| r.id == id).ok_or(Error::NotFound)?;
        let game = self.game(time_zone, now_millis)?;
        if !game.settings.enabled || !game.settings.rewards || game.rewards_locked {
            return Err(Error::InvalidGame);
        }
        if game.points < reward.cost {
            return Err(Error::NotEnoughPoints);
        }
        let purchase = new_id();
        self.conn.execute(
            "INSERT INTO game_points (kind, source, target_id, amount, at) VALUES ('reward', ?1, ?2, ?3, ?4)",
            params![purchase, id, -i64::from(reward.cost), now_millis],
        )?;
        Ok(purchase)
    }

    pub fn cancel_purchase(&mut self, purchase_id: &str) -> Result<()> {
        changed(self.conn.execute("DELETE FROM game_points WHERE kind = 'reward' AND source = ?1", [purchase_id])?)
    }

    // Outils internes

    /// Termine les jours passés et tient à jour la victoire du jour.
    fn settle(&mut self, time_zone: &str, now_millis: i64) -> Result<()> {
        let settings = self.game_settings()?;
        if !settings.enabled {
            return Ok(());
        }
        let (tz, now) = clock(time_zone, now_millis)?;
        let today = self.day(&tz, now)?.start.date();
        let yesterday = today.yesterday().map_err(|_| Error::InvalidReminder)?;
        let settled: Date = self.setting::<String>("game_settled")?.and_then(|d| d.parse().ok()).unwrap_or(yesterday);

        let started = self.setting::<String>("game_started")?;
        let mut day = settled;
        while day < yesterday {
            day = day.tomorrow().map_err(|_| Error::InvalidReminder)?;
            self.update_win(&settings, &tz, day)?;
            let recent = (today - day).get_days() as i64 <= MAX_BITES;
            if settings.boss && settings.losses && recent && started != Some(day.to_string()) && !self.won(day)? {
                let target = goal(&settings, self.is_study_day(&settings, day)?);
                let missing = target.saturating_sub(self.tasks_done(&tz, day)?);
                let lost = (i64::from(missing) * BITE_POINTS).min(self.balance()?);
                if lost > 0 {
                    self.conn.execute(
                        "INSERT OR IGNORE INTO game_points (kind, source, amount, at) VALUES ('bite', ?1, ?2, ?3)",
                        params![day.to_string(), -lost, now_millis],
                    )?;
                }
            }
        }
        if day > settled {
            put(&self.conn, "game_settled", day.to_string())?;
        }
        self.update_win(&settings, &tz, today)
    }

    /// Donne le butin une fois l'objectif atteint, et le reprend si une tâche décochée l'annule.
    /// Changer l'objectif après la victoire ne la retire pas.
    fn update_win(&mut self, settings: &GameSettings, tz: &TimeZone, day: Date) -> Result<()> {
        if !settings.boss {
            return Ok(());
        }
        let done = self.tasks_done(tz, day)?;
        self.conn.execute(
            "DELETE FROM game_points WHERE kind = 'boss' AND source = ?1 AND needed > ?2",
            params![day.to_string(), done],
        )?;
        let study = self.is_study_day(settings, day)?;
        let needed = goal(settings, study);
        if done >= needed {
            let points = BOSS_POINTS + if study { STUDY_BONUS } else { 0 };
            self.conn.execute(
                "INSERT OR IGNORE INTO game_points (kind, source, amount, at, needed) VALUES ('boss', ?1, ?2, ?3, ?4)",
                params![day.to_string(), points, now(), needed],
            )?;
        }
        Ok(())
    }

    fn won(&self, day: Date) -> Result<bool> {
        Ok(self
            .conn
            .prepare_cached("SELECT EXISTS (SELECT 1 FROM game_points WHERE kind = 'boss' AND source = ?1)")?
            .query_row([day.to_string()], |r| r.get(0))?)
    }

    fn tasks_done(&self, tz: &TimeZone, day: Date) -> Result<u32> {
        let from = self.day_start_at(tz, day)?;
        let to = self.day_start_at(tz, day.tomorrow().map_err(|_| Error::InvalidReminder)?)?;
        Ok(self
            .conn
            .prepare_cached("SELECT COUNT(*) FROM game_points WHERE kind = 'task' AND at >= ?1 AND at < ?2")?
            .query_row([from.as_millisecond(), to.as_millisecond()], |r| r.get(0))?)
    }

    fn day_start_at(&self, tz: &TimeZone, day: Date) -> Result<Timestamp> {
        let minutes = self.day_start()?;
        tz.to_timestamp(day.at((minutes / 60) as i8, (minutes % 60) as i8, 0, 0)).map_err(|_| Error::InvalidReminder)
    }

    fn is_study_day(&self, settings: &GameSettings, day: Date) -> Result<bool> {
        Ok(settings.study && self.setting::<String>("game_study_day")? == Some(day.to_string()))
    }

    fn balance(&self) -> Result<i64> {
        Ok(self.conn.prepare_cached("SELECT COALESCE(SUM(amount), 0) FROM game_points")?.query_row([], |r| r.get(0))?)
    }

    fn unseen_bite(&self) -> Result<Option<Bite>> {
        let bite = self
            .conn
            .prepare_cached(
                "SELECT COUNT(*), COALESCE(-SUM(amount), 0) FROM game_points
                 WHERE kind = 'bite'
                   AND source > COALESCE((SELECT value FROM settings WHERE key = 'game_bite_seen'), '')",
            )?
            .query_row([], |r| Ok(Bite { days: r.get(0)?, points: r.get(1)? }))?;
        Ok((bite.days > 0).then_some(bite))
    }

    fn setting<T: FromSql>(&self, key: &str) -> Result<Option<T>> {
        Ok(self
            .conn
            .prepare_cached("SELECT value FROM settings WHERE key = ?1")?
            .query_row([key], |r| r.get(0))
            .optional()?)
    }
}

/// À appeler juste après avoir coché l'élément à l'instant `at`.
pub(crate) fn item_checked(conn: &Connection, item_id: &str, at: i64) -> rusqlite::Result<()> {
    conn.execute(
        "INSERT OR IGNORE INTO game_points (kind, source, target_id, amount, at)
         SELECT 'task', i.id || ' ' || ?2, i.id, ?3, ?2
         FROM items i JOIN lists l ON l.id = i.list_id
         WHERE i.id = ?1
           AND EXISTS (SELECT 1 FROM settings WHERE key = 'game_enabled' AND value = 1)
           AND l.kind <> 'template'
           AND (COALESCE(l.in_game, l.kind = 'routine')
                OR (l.kind = 'simple' AND EXISTS (
                    SELECT 1 FROM reminders WHERE item_id = i.id AND deleted_at IS NULL)))",
        params![item_id, at, TASK_POINTS],
    )?;
    Ok(())
}

/// À appeler juste avant de décocher l'élément.
pub(crate) fn item_unchecked(conn: &Connection, item_id: &str) -> rusqlite::Result<()> {
    conn.execute(
        "DELETE FROM game_points WHERE kind = 'task'
           AND source = (SELECT id || ' ' || checked_at FROM items WHERE id = ?1)",
        [item_id],
    )?;
    Ok(())
}

/// Échéance faite sans case cochée : rappel d'une liste simple, ou rappel qui se répète.
pub(crate) fn occurrence_done(conn: &Connection, reminder_id: &str, occurrence: &str, at: i64) -> rusqlite::Result<()> {
    conn.execute(
        "INSERT OR IGNORE INTO game_points (kind, source, target_id, amount, at)
         SELECT 'task', r.id || ' ' || ?2, r.id, ?4, ?3
         FROM reminders r JOIN lists l ON l.id = r.list_id
         WHERE r.id = ?1 AND l.kind = 'simple'
           AND EXISTS (SELECT 1 FROM settings WHERE key = 'game_enabled' AND value = 1)",
        params![reminder_id, occurrence, at, TASK_POINTS],
    )?;
    Ok(())
}

fn goal(settings: &GameSettings, study: bool) -> u32 {
    settings.goal + if study { STUDY_TASKS } else { 0 }
}

fn valid_cost(cost: u32) -> Result<u32> {
    if (1..=MAX_COST).contains(&cost) { Ok(cost) } else { Err(Error::InvalidGame) }
}

fn insert_reward(conn: &Connection, name: &str, cost: u32) -> Result<String> {
    let id = new_id();
    conn.execute(
        "INSERT INTO rewards (id, name, cost, updated_at) VALUES (?1, ?2, ?3, ?4)",
        params![id, name, cost, now()],
    )?;
    Ok(id)
}

fn put(conn: &Connection, key: &str, value: impl rusqlite::ToSql) -> Result<()> {
    conn.execute(
        "INSERT INTO settings (key, value) VALUES (?1, ?2)
         ON CONFLICT (key) DO UPDATE SET value = excluded.value",
        params![key, value],
    )?;
    Ok(())
}
