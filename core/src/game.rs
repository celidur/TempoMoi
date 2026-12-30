//! Mode jeu facultatif : chaque tâche faite rapporte des points et frappe le boss du jour.
//!
//! Tout gain ou dépense est une ligne de `game_points`. Le solde est leur somme :
//! annuler revient à retirer la ligne. Les pas sur la carte, les butins, l'équipement et les séances
//! de concentration sont aussi des lignes.

use jiff::{Timestamp, civil::Date, tz::TimeZone};
use rusqlite::{Connection, OptionalExtension, params};
use serde::{Deserialize, Serialize};

use crate::{
    Error, Result, Store,
    reminders::clock,
    store::{changed, new_id, now, put, required},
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
/// En plus à chaque zone de la carte, pour le butin et la morsure, jusqu'à `MAX_STRENGTH`.
const ZONE_POINTS: i64 = 10;
const ZONE_BITE: i64 = 5;
const MAX_STRENGTH: u32 = 3;
const STEPS: u32 = 5;
const MAX_NAME: usize = 20;
/// Tâches faites depuis l'activation du jeu pour que le compagnon grandisse.
const GROWTH: [u32; 2] = [10, 100];
/// Place sur le compagnon et prix. Deux objets de la même place ne se portent pas ensemble.
const GEAR: [(&str, &str, u32); 5] = [
    ("glasses", "face", 100),
    ("hat", "head", 150),
    ("cape", "back", 300),
    ("sword", "hand", 500),
    ("crown", "head", 800),
];
const COLORS: [&str; 6] = ["blue", "green", "orange", "red", "purple", "gray"];
const EXAMPLES: [(&str, u32); 3] =
    [("Pause café de 15 minutes", 30), ("Un épisode de série", 60), ("Soirée jeu vidéo", 150)];

/// Ce que l'utilisateur a choisi dans les réglages. Tout est désactivé tant que `enabled` est faux.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(default)]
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
    pub map: bool,
    /// Prix d'un pas sur la carte, de 50 à 500.
    pub step_cost: u32,
    /// Un gardien barre la sortie de chaque zone.
    pub guardians: bool,
    /// Une tâche de plus par zone pour battre le boss, trois au plus.
    pub stronger: bool,
    /// Un boss battu laisse parfois un butin.
    pub loot: bool,
    pub focus: bool,
    /// Durée d'une séance de concentration, de 5 à 60.
    pub focus_minutes: u32,
    pub companion: bool,
}

impl Default for GameSettings {
    fn default() -> Self {
        Self {
            enabled: false,
            boss: true,
            losses: true,
            rewards: true,
            study: true,
            goal: 3,
            map: true,
            step_cost: 200,
            guardians: true,
            stronger: true,
            loot: true,
            focus: true,
            focus_minutes: 25,
            companion: true,
        }
    }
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
    /// `None` si la carte est désactivée, comme les trois champs suivants.
    pub map: Option<GameMap>,
    pub loot: Option<LootBag>,
    pub focus: Option<Focus>,
    pub companion: Option<Pet>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct GameMap {
    /// À partir de 0. Les six premières ont un nom.
    pub zone: u32,
    /// Place dans la zone, de 0 à `steps - 1`.
    pub step: u32,
    pub steps: u32,
    pub step_cost: u32,
    /// Présent sur la dernière case de la zone, même battu.
    pub guardian: Option<Guardian>,
    /// Assez de points, et pas de gardien debout.
    pub can_advance: bool,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Guardian {
    /// Tâches encore à faire pour le battre, sur autant de jours qu'il faut.
    pub left: u32,
    pub life: u32,
    pub reward: u32,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Loot {
    /// Des points en plus.
    Treasure,
    /// Évite la prochaine morsure.
    Shield,
    /// Un coup d'avance sur le boss du lendemain.
    Potion,
}

impl Loot {
    fn as_str(self) -> &'static str {
        match self {
            Self::Treasure => "treasure",
            Self::Shield => "shield",
            Self::Potion => "potion",
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct LootBag {
    /// Laissé par le boss du jour.
    pub found: Option<Loot>,
    pub treasure: u32,
    pub shields: u32,
    /// La potion d'hier donne un coup d'avance aujourd'hui.
    pub head_start: bool,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Focus {
    pub minutes: u32,
    pub points: u32,
    /// Fin de la séance en cours.
    pub ends_at: Option<i64>,
    pub done_today: u32,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Pet {
    /// Vide tant que l'utilisateur ne l'a pas nommé.
    pub name: String,
    /// Une couleur de liste.
    pub color: String,
    /// 0 : œuf, 1 : petit, 2 : grand.
    pub stage: u8,
    /// Tâches encore à faire avant de grandir.
    pub next_stage: Option<u32>,
    pub gear: Vec<Gear>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Gear {
    pub id: String,
    pub cost: u32,
    pub owned: bool,
    pub worn: bool,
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
        let number = |key, default| Ok::<_, Error>(self.setting::<u32>(key)?.unwrap_or(default));
        let d = GameSettings::default();
        Ok(GameSettings {
            enabled: flag("game_enabled", d.enabled)?,
            boss: flag("game_boss", d.boss)?,
            losses: flag("game_losses", d.losses)?,
            rewards: flag("game_rewards", d.rewards)?,
            study: flag("game_study", d.study)?,
            goal: number("game_goal", d.goal)?,
            map: flag("game_map", d.map)?,
            step_cost: number("game_step_cost", d.step_cost)?,
            guardians: flag("game_guardians", d.guardians)?,
            stronger: flag("game_stronger", d.stronger)?,
            loot: flag("game_loot", d.loot)?,
            focus: flag("game_focus", d.focus)?,
            focus_minutes: number("game_focus_minutes", d.focus_minutes)?,
            companion: flag("game_companion", d.companion)?,
        })
    }

    pub fn set_game_settings(&mut self, settings: GameSettings, time_zone: &str, now_millis: i64) -> Result<()> {
        valid_settings(&settings)?;
        // Les jours passés se jouent avec les règles d'avant.
        self.settle(time_zone, now_millis)?;
        let (tz, now) = clock(time_zone, now_millis)?;
        let today = self.day(&tz, now)?.start.date();
        let starting = settings.enabled && !self.game_settings()?.enabled;

        let tx = self.conn.transaction()?;
        put_settings(&tx, &settings)?;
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
        let goal_today = self.goal(&settings, &tz, today)?;
        let done_today = self.tasks_done(&tz, today)?;
        let defeated = done_today >= goal_today || self.won(today)?;
        let points = self.balance()?.max(0);
        let loot = if settings.boss && settings.loot { Some(self.loot_bag(today)?) } else { None };
        let shielded = loot.as_ref().is_some_and(|l| l.shields > 0);
        let threat = if settings.enabled && settings.boss && settings.losses && !defeated && !shielded {
            let bite = BITE_POINTS + ZONE_BITE * i64::from(self.strength(&settings, &tz, today)?);
            (i64::from(goal_today - done_today) * bite).min(points)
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
            map: if settings.map { Some(self.map(&settings, points)?) } else { None },
            loot,
            focus: if settings.focus { Some(self.focus(&settings, &tz, today)?) } else { None },
            companion: if settings.companion { Some(self.companion()?) } else { None },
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

    // Carte

    /// Achète un pas sur la carte.
    pub fn advance(&mut self, time_zone: &str, now_millis: i64) -> Result<()> {
        let game = self.game(time_zone, now_millis)?;
        let map = game.map.filter(|_| game.settings.enabled).ok_or(Error::InvalidGame)?;
        if map.guardian.is_some_and(|g| g.left > 0) {
            return Err(Error::InvalidGame);
        }
        if game.points < map.step_cost {
            return Err(Error::NotEnoughPoints);
        }
        self.conn.execute(
            "INSERT INTO game_points (kind, source, amount, at) VALUES ('step', ?1, ?2, ?3)",
            params![(self.position()? + 1).to_string(), -i64::from(map.step_cost), now_millis],
        )?;
        Ok(())
    }

    /// Revient d'un pas et rend les points. Impossible après avoir battu le gardien de la case.
    pub fn undo_advance(&mut self) -> Result<()> {
        let position = self.position()?;
        if position == 0 || self.guardian_beaten(position / STEPS)? {
            return Err(Error::InvalidGame);
        }
        changed(
            self.conn.execute("DELETE FROM game_points WHERE kind = 'step' AND source = ?1", [position.to_string()])?,
        )
    }

    // Concentration

    /// Renvoie la fin de la séance. Les points arrivent alors, au prochain appel de `game`.
    pub fn start_focus(&mut self, time_zone: &str, now_millis: i64) -> Result<i64> {
        let game = self.game(time_zone, now_millis)?;
        let focus = game.focus.filter(|f| game.settings.enabled && f.ends_at.is_none()).ok_or(Error::InvalidGame)?;
        let end = now_millis + minutes(focus.minutes);
        put(&self.conn, "game_focus_end", end)?;
        put(&self.conn, "game_focus_points", focus.points)?;
        Ok(end)
    }

    /// Arrête la séance en cours, sans points.
    pub fn cancel_focus(&mut self) -> Result<()> {
        self.conn.execute("DELETE FROM settings WHERE key IN ('game_focus_end', 'game_focus_points')", [])?;
        Ok(())
    }

    // Compagnon

    /// Un nom vide revient au nom par défaut de l'app.
    pub fn set_companion(&mut self, name: &str, color: &str) -> Result<()> {
        let name = name.trim();
        valid_companion(name, color)?;
        put(&self.conn, "game_companion_name", name)?;
        put(&self.conn, "game_companion_color", color)
    }

    /// Achète un objet et le met au compagnon.
    pub fn buy_gear(&mut self, id: &str, time_zone: &str, now_millis: i64) -> Result<()> {
        let (_, _, cost) = *gear(id).ok_or(Error::NotFound)?;
        let game = self.game(time_zone, now_millis)?;
        let companion = game.companion.filter(|_| game.settings.enabled).ok_or(Error::InvalidGame)?;
        if companion.gear.iter().any(|g| g.id == id && g.owned) {
            return Err(Error::InvalidGame);
        }
        if game.points < cost {
            return Err(Error::NotEnoughPoints);
        }
        self.conn.execute(
            "INSERT INTO game_points (kind, source, amount, at) VALUES ('gear', ?1, ?2, ?3)",
            params![id, -i64::from(cost), now_millis],
        )?;
        self.wear_gear(id, true)
    }

    /// Annule un achat et rend les points.
    pub fn return_gear(&mut self, id: &str) -> Result<()> {
        changed(self.conn.execute("DELETE FROM game_points WHERE kind = 'gear' AND source = ?1", [id])?)
    }

    /// Met ou retire un objet acheté. Le mettre retire celui de la même place.
    pub fn wear_gear(&mut self, id: &str, worn: bool) -> Result<()> {
        let (_, place, _) = *gear(id).ok_or(Error::NotFound)?;
        let tx = self.conn.transaction()?;
        if worn {
            for (other, _, _) in GEAR.iter().filter(|g| g.1 == place) {
                wear(&tx, other, false)?;
            }
        }
        changed(wear(&tx, id, worn)?)?;
        tx.commit()?;
        Ok(())
    }

    // Outils internes

    /// Termine les jours passés et tient à jour la victoire du jour.
    fn settle(&mut self, time_zone: &str, now_millis: i64) -> Result<()> {
        let settings = self.game_settings()?;
        if !settings.enabled {
            return Ok(());
        }
        let (tz, now) = clock(time_zone, now_millis)?;
        self.finish_focus(now_millis)?;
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
                let target = self.goal(&settings, &tz, day)?;
                let missing = target.saturating_sub(self.tasks_done(&tz, day)?);
                let bite = BITE_POINTS + ZONE_BITE * i64::from(self.strength(&settings, &tz, day)?);
                let lost = (i64::from(missing) * bite).min(self.balance()?);
                if lost > 0 && !(settings.loot && self.use_shield(day)?) {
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
        self.update_win(&settings, &tz, today)?;
        self.update_guardian(&settings)
    }

    /// Donne le butin une fois l'objectif atteint, et le reprend si une tâche décochée l'annule.
    /// Changer l'objectif après la victoire ne la retire pas.
    fn update_win(&mut self, settings: &GameSettings, tz: &TimeZone, day: Date) -> Result<()> {
        if !settings.boss {
            return Ok(());
        }
        let done = self.tasks_done(tz, day)?;
        self.conn.execute(
            "DELETE FROM game_points
             WHERE kind IN ('boss', 'treasure', 'shield', 'potion') AND source = ?1 AND needed > ?2",
            params![day.to_string(), done],
        )?;
        let needed = self.goal(settings, tz, day)?;
        if done < needed {
            return Ok(());
        }
        let study = self.is_study_day(settings, day)?;
        let points = BOSS_POINTS
            + ZONE_POINTS * i64::from(self.strength(settings, tz, day)?)
            + if study { STUDY_BONUS } else { 0 };
        let mut won = vec![("boss", points)];
        // Sans surprise le premier jour, le temps de découvrir le jeu.
        if settings.loot && self.setting::<String>("game_started")? != Some(day.to_string()) {
            match loot(day, settings.losses) {
                Some(Loot::Treasure) => won.push(("treasure", points)),
                Some(found) => won.push((found.as_str(), 0)),
                None => {}
            }
        }
        if !self.won(day)? {
            for (kind, amount) in won {
                self.conn.execute(
                    "INSERT OR IGNORE INTO game_points (kind, source, amount, at, needed) VALUES (?1, ?2, ?3, ?4, ?5)",
                    params![kind, day.to_string(), amount, now(), needed],
                )?;
            }
        }
        Ok(())
    }

    /// Tâches à faire ce jour-là pour battre le boss.
    fn goal(&self, settings: &GameSettings, tz: &TimeZone, day: Date) -> Result<u32> {
        let study = if self.is_study_day(settings, day)? { STUDY_TASKS } else { 0 };
        let goal = settings.goal + study + self.strength(settings, tz, day)?;
        let yesterday = day.yesterday().map_err(|_| Error::InvalidReminder)?;
        let head_start = settings.loot && self.has("potion", &yesterday.to_string())?;
        Ok(if head_start { (goal - 1).max(1) } else { goal })
    }

    /// Force du boss, selon la zone atteinte au début de la journée : avancer ne change pas le boss du jour.
    fn strength(&self, settings: &GameSettings, tz: &TimeZone, day: Date) -> Result<u32> {
        if !settings.map || !settings.stronger {
            return Ok(0);
        }
        let start = self.day_start_at(tz, day)?;
        let position = self.count("SELECT COUNT(*) FROM game_points WHERE kind = 'step' AND at < ?1", start)?;
        Ok((position / STEPS).min(MAX_STRENGTH))
    }

    fn position(&self) -> Result<u32> {
        Ok(self
            .conn
            .prepare_cached("SELECT COUNT(*) FROM game_points WHERE kind = 'step'")?
            .query_row([], |r| r.get(0))?)
    }

    fn map(&self, settings: &GameSettings, points: i64) -> Result<GameMap> {
        let position = self.position()?;
        let guardian = self.guardian(settings, position)?;
        Ok(GameMap {
            zone: position / STEPS,
            step: position % STEPS,
            steps: STEPS,
            step_cost: settings.step_cost,
            guardian,
            can_advance: settings.enabled
                && points >= i64::from(settings.step_cost)
                && guardian.is_none_or(|g| g.left == 0),
        })
    }

    /// Le gardien de la dernière case perd une vie par tâche faite depuis l'arrivée.
    fn guardian(&self, settings: &GameSettings, position: u32) -> Result<Option<Guardian>> {
        if !settings.guardians || position % STEPS != STEPS - 1 {
            return Ok(None);
        }
        let zone = position / STEPS;
        let life = STEPS * (settings.goal + zone.min(STEPS));
        let left = if self.guardian_beaten(zone)? { 0 } else { life.saturating_sub(self.guardian_hits(position)?) };
        Ok(Some(Guardian { left, life, reward: 150 + 50 * zone.min(STEPS) }))
    }

    fn guardian_hits(&self, position: u32) -> Result<u32> {
        Ok(self
            .conn
            .prepare_cached(
                "SELECT COUNT(*) FROM game_points WHERE kind = 'task'
                   AND at >= (SELECT at FROM game_points WHERE kind = 'step' AND source = ?1)",
            )?
            .query_row([position.to_string()], |r| r.get(0))?)
    }

    fn guardian_beaten(&self, zone: u32) -> Result<bool> {
        self.has("guardian", &zone.to_string())
    }

    /// Donne la récompense du gardien, et la reprend si une tâche décochée le relève.
    fn update_guardian(&mut self, settings: &GameSettings) -> Result<()> {
        let position = self.position()?;
        if !settings.map || !settings.guardians || position % STEPS != STEPS - 1 {
            return Ok(());
        }
        self.conn.execute(
            "DELETE FROM game_points WHERE kind = 'guardian' AND source = ?1 AND needed > ?2",
            params![(position / STEPS).to_string(), self.guardian_hits(position)?],
        )?;
        if let Some(guardian) = self.guardian(settings, position)?
            && guardian.left == 0
        {
            self.conn.execute(
                "INSERT OR IGNORE INTO game_points (kind, source, amount, at, needed)
                 VALUES ('guardian', ?1, ?2, ?3, ?4)",
                params![(position / STEPS).to_string(), guardian.reward, now(), guardian.life],
            )?;
        }
        Ok(())
    }

    fn loot_bag(&self, today: Date) -> Result<LootBag> {
        let day = today.to_string();
        let mut found = None;
        for loot in [Loot::Treasure, Loot::Shield, Loot::Potion] {
            if self.has(loot.as_str(), &day)? {
                found = Some(loot);
            }
        }
        let yesterday = today.yesterday().map_err(|_| Error::InvalidReminder)?;
        let mut treasure = self.conn.prepare_cached(
            "SELECT COALESCE(SUM(amount), 0) FROM game_points WHERE kind = 'treasure' AND source = ?1",
        )?;
        let mut shields =
            self.conn.prepare_cached("SELECT COUNT(*) FROM game_points WHERE kind = 'shield' AND target_id IS NULL")?;
        Ok(LootBag {
            found,
            treasure: treasure.query_row([&day], |r| r.get(0))?,
            shields: shields.query_row([], |r| r.get(0))?,
            head_start: self.has("potion", &yesterday.to_string())?,
        })
    }

    /// Dépense le plus ancien bouclier pour ce jour.
    fn use_shield(&self, day: Date) -> Result<bool> {
        let used = self.conn.execute(
            "UPDATE game_points SET target_id = ?1 WHERE kind = 'shield' AND source =
                 (SELECT MIN(source) FROM game_points WHERE kind = 'shield' AND target_id IS NULL AND source < ?1)",
            [day.to_string()],
        )?;
        Ok(used > 0)
    }

    fn focus(&self, settings: &GameSettings, tz: &TimeZone, today: Date) -> Result<Focus> {
        let start = self.day_start_at(tz, today)?;
        Ok(Focus {
            minutes: settings.focus_minutes,
            points: focus_points(settings.focus_minutes),
            ends_at: self.setting("game_focus_end")?,
            done_today: self.count("SELECT COUNT(*) FROM game_points WHERE kind = 'focus' AND at >= ?1", start)?,
        })
    }

    fn finish_focus(&mut self, now_millis: i64) -> Result<()> {
        let Some(end) = self.setting::<i64>("game_focus_end")?.filter(|end| *end <= now_millis) else {
            return Ok(());
        };
        let points: u32 = self.setting("game_focus_points")?.unwrap_or(0);
        self.conn.execute(
            "INSERT OR IGNORE INTO game_points (kind, source, amount, at) VALUES ('focus', ?1, ?2, ?3)",
            params![end.to_string(), points, end],
        )?;
        self.cancel_focus()
    }

    fn companion(&self) -> Result<Pet> {
        let tasks: u32 =
            self.conn.query_row("SELECT COUNT(*) FROM game_points WHERE kind = 'task'", [], |r| r.get(0))?;
        let mut stmt = self
            .conn
            .prepare_cached("SELECT target_id IS NOT NULL FROM game_points WHERE kind = 'gear' AND source = ?1")?;
        let gear = GEAR
            .iter()
            .map(|(id, _, cost)| {
                let worn = stmt.query_row([id], |r| r.get::<_, bool>(0)).optional()?;
                Ok(Gear { id: (*id).into(), cost: *cost, owned: worn.is_some(), worn: worn == Some(true) })
            })
            .collect::<Result<_>>()?;
        Ok(Pet {
            name: self.setting("game_companion_name")?.unwrap_or_default(),
            color: self.setting("game_companion_color")?.unwrap_or_else(|| COLORS[0].into()),
            stage: GROWTH.iter().filter(|&&needed| tasks >= needed).count() as u8,
            next_stage: GROWTH.iter().find(|&&needed| tasks < needed).map(|needed| needed - tasks),
            gear,
        })
    }

    fn has(&self, kind: &str, source: &str) -> Result<bool> {
        Ok(self
            .conn
            .prepare_cached("SELECT EXISTS (SELECT 1 FROM game_points WHERE kind = ?1 AND source = ?2)")?
            .query_row([kind, source], |r| r.get(0))?)
    }

    fn count(&self, sql: &str, from: Timestamp) -> Result<u32> {
        Ok(self.conn.prepare_cached(sql)?.query_row([from.as_millisecond()], |r| r.get(0))?)
    }

    fn won(&self, day: Date) -> Result<bool> {
        self.has("boss", &day.to_string())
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

/// Un boss battu sur cinq laisse un butin. Il ne dépend que de la date : décocher puis recocher ne le change pas.
fn loot(day: Date, losses: bool) -> Option<Loot> {
    let days = i64::from(day.year()) * 372 + i64::from(day.month()) * 31 + i64::from(day.day());
    // Mélange de splitmix64.
    let mut draw = (days as u64).wrapping_mul(0x9E37_79B9_7F4A_7C15);
    draw = (draw ^ (draw >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
    draw = (draw ^ (draw >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
    draw ^= draw >> 31;
    if !draw.is_multiple_of(5) {
        return None;
    }
    Some(match draw / 5 % 3 {
        // Sans perte de points, un bouclier ne servirait à rien.
        0 if losses => Loot::Shield,
        1 => Loot::Potion,
        _ => Loot::Treasure,
    })
}

fn focus_points(minutes: u32) -> u32 {
    minutes * 2 / 5
}

fn minutes(count: u32) -> i64 {
    i64::from(count) * 60_000
}

fn gear(id: &str) -> Option<&'static (&'static str, &'static str, u32)> {
    GEAR.iter().find(|g| g.0 == id)
}

fn wear(conn: &Connection, id: &str, worn: bool) -> rusqlite::Result<usize> {
    conn.execute(
        "UPDATE game_points SET target_id = ?2 WHERE kind = 'gear' AND source = ?1",
        params![id, worn.then_some("worn")],
    )
}

pub(crate) fn put_settings(conn: &Connection, s: &GameSettings) -> Result<()> {
    for (key, value) in [
        ("game_enabled", s.enabled),
        ("game_boss", s.boss),
        ("game_losses", s.losses),
        ("game_rewards", s.rewards),
        ("game_study", s.study),
        ("game_map", s.map),
        ("game_guardians", s.guardians),
        ("game_stronger", s.stronger),
        ("game_loot", s.loot),
        ("game_focus", s.focus),
        ("game_companion", s.companion),
    ] {
        put(conn, key, value)?;
    }
    put(conn, "game_goal", s.goal)?;
    put(conn, "game_step_cost", s.step_cost)?;
    put(conn, "game_focus_minutes", s.focus_minutes)
}

pub(crate) fn valid_settings(s: &GameSettings) -> Result<()> {
    let valid =
        (1..=MAX_GOAL).contains(&s.goal) && (50..=500).contains(&s.step_cost) && (5..=60).contains(&s.focus_minutes);
    if valid { Ok(()) } else { Err(Error::InvalidGame) }
}

pub(crate) fn valid_companion(name: &str, color: &str) -> Result<()> {
    if name.chars().count() <= MAX_NAME && COLORS.contains(&color) { Ok(()) } else { Err(Error::InvalidGame) }
}

pub(crate) fn is_gear(id: &str) -> bool {
    gear(id).is_some()
}

pub(crate) fn valid_cost(cost: u32) -> Result<u32> {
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
