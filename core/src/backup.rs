//! Export et import de toutes les données dans un fichier JSON lisible.
//!
//! Importer ne supprime rien : une liste absente ou supprimée revient telle qu'elle est dans le fichier,
//! et dans une liste toujours présente, la version la plus récente de chaque élément gagne.

use std::collections::{HashMap, HashSet};

use jiff::{Timestamp, civil::Date};
use rusqlite::{OptionalExtension, Row, Transaction, params};
use serde::{Deserialize, Serialize};
use uuid::Uuid;

use crate::{
    Error, GameSettings, ListKind, Repeat, Result, Store, Theme,
    game::{is_gear, put_settings, valid_companion, valid_cost, valid_settings},
    reminders::parse,
    store::{now, put, required},
};

const APP: &str = "tempomoi";
/// À augmenter quand une ancienne version de l'app lirait mal le fichier.
const VERSION: u32 = 2;

/// Ce que l'import a ajouté ou modifié.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct ImportSummary {
    pub lists: u32,
    pub items: u32,
    pub reminders: u32,
    /// La partie du fichier a été reprise, car ce téléphone n'en avait pas.
    pub game: bool,
}

#[derive(Deserialize)]
struct Header {
    app: String,
    version: u32,
}

#[derive(Serialize, Deserialize)]
struct Backup {
    app: String,
    version: u32,
    exported_at: String,
    lists: Vec<List>,
    items: Vec<Item>,
    reminders: Vec<Reminder>,
    day_start: Option<u32>,
    theme: Option<String>,
    game: Option<Game>,
}

#[derive(Serialize, Deserialize)]
struct List {
    id: String,
    name: String,
    kind: String,
    color: String,
    icon: String,
    position: i64,
    in_game: Option<bool>,
    updated_at: i64,
}

#[derive(Serialize, Deserialize)]
struct Item {
    id: String,
    list_id: String,
    text: String,
    quantity: Option<String>,
    note: Option<String>,
    position: i64,
    checked_at: Option<i64>,
    updated_at: i64,
}

#[derive(Serialize, Deserialize)]
struct Reminder {
    id: String,
    list_id: String,
    item_id: Option<String>,
    starts_at: String,
    repeat: String,
    alarm: bool,
    done_through: Option<String>,
    snoozed_occurrence: Option<String>,
    snoozed_until: Option<i64>,
    created_at: i64,
    updated_at: i64,
}

#[derive(Serialize, Deserialize)]
struct Game {
    #[serde(flatten)]
    settings: GameSettings,
    #[serde(default)]
    companion_name: Option<String>,
    #[serde(default)]
    companion_color: Option<String>,
    /// Dates qui font avancer la partie, rangées sous leur clé de réglage.
    dates: HashMap<String, String>,
    points: Vec<Points>,
    prizes: Vec<Prize>,
}

const GAME_DATES: [&str; 4] = ["game_settled", "game_started", "game_study_day", "game_bite_seen"];

#[derive(Serialize, Deserialize)]
struct Points {
    kind: String,
    source: String,
    target_id: Option<String>,
    amount: i64,
    at: i64,
    needed: Option<u32>,
}

#[derive(Serialize, Deserialize)]
struct Prize {
    id: String,
    name: String,
    cost: u32,
    updated_at: i64,
}

impl Store {
    /// Toutes les données, sans ce qui a été supprimé.
    pub fn export_backup(&self) -> Result<String> {
        let backup = Backup {
            app: APP.into(),
            version: VERSION,
            exported_at: Timestamp::now().to_string(),
            lists: self.rows(
                "SELECT id, name, kind, color, icon, position, in_game, updated_at
                 FROM lists WHERE deleted_at IS NULL ORDER BY position, id",
                |r| {
                    Ok(List {
                        id: r.get(0)?,
                        name: r.get(1)?,
                        kind: r.get(2)?,
                        color: r.get(3)?,
                        icon: r.get(4)?,
                        position: r.get(5)?,
                        in_game: r.get(6)?,
                        updated_at: r.get(7)?,
                    })
                },
            )?,
            items: self.rows(
                "SELECT i.id, i.list_id, i.text, i.quantity, i.note, i.position, i.checked_at, i.updated_at
                 FROM items i JOIN lists l ON l.id = i.list_id AND l.deleted_at IS NULL
                 WHERE i.deleted_at IS NULL ORDER BY l.position, l.id, i.position, i.id",
                |r| {
                    Ok(Item {
                        id: r.get(0)?,
                        list_id: r.get(1)?,
                        text: r.get(2)?,
                        quantity: r.get(3)?,
                        note: r.get(4)?,
                        position: r.get(5)?,
                        checked_at: r.get(6)?,
                        updated_at: r.get(7)?,
                    })
                },
            )?,
            reminders: self.rows(
                "SELECT r.id, r.list_id, r.item_id, r.starts_at, r.repeat, r.alarm, r.done_through,
                        r.snoozed_occurrence, r.snoozed_until, r.created_at, r.updated_at
                 FROM reminders r JOIN lists l ON l.id = r.list_id AND l.deleted_at IS NULL
                 LEFT JOIN items i ON i.id = r.item_id
                 WHERE r.deleted_at IS NULL AND i.deleted_at IS NULL ORDER BY r.id",
                |r| {
                    Ok(Reminder {
                        id: r.get(0)?,
                        list_id: r.get(1)?,
                        item_id: r.get(2)?,
                        starts_at: r.get(3)?,
                        repeat: r.get(4)?,
                        alarm: r.get(5)?,
                        done_through: r.get(6)?,
                        snoozed_occurrence: r.get(7)?,
                        snoozed_until: r.get(8)?,
                        created_at: r.get(9)?,
                        updated_at: r.get(10)?,
                    })
                },
            )?,
            day_start: self.setting("day_start")?,
            theme: self.setting("theme")?,
            game: self.export_game()?,
        };
        serde_json::to_string_pretty(&backup).map_err(|_| Error::InvalidBackup)
    }

    fn export_game(&self) -> Result<Option<Game>> {
        // Le jeu n'a jamais été activé.
        if self.setting::<bool>("game_enabled")?.is_none() {
            return Ok(None);
        }
        let mut dates = HashMap::new();
        for key in GAME_DATES {
            if let Some(date) = self.setting::<String>(key)? {
                dates.insert(key.to_string(), date);
            }
        }
        let points = self.rows(
            "SELECT kind, source, target_id, amount, at, needed FROM game_points ORDER BY at, source",
            |r| {
                Ok(Points {
                    kind: r.get(0)?,
                    source: r.get(1)?,
                    target_id: r.get(2)?,
                    amount: r.get(3)?,
                    at: r.get(4)?,
                    needed: r.get(5)?,
                })
            },
        )?;
        let prizes = self
            .rows("SELECT id, name, cost, updated_at FROM rewards WHERE deleted_at IS NULL ORDER BY id", |r| {
                Ok(Prize { id: r.get(0)?, name: r.get(1)?, cost: r.get(2)?, updated_at: r.get(3)? })
            })?;
        Ok(Some(Game {
            settings: self.game_settings()?,
            companion_name: self.setting("game_companion_name")?,
            companion_color: self.setting("game_companion_color")?,
            dates,
            points,
            prizes,
        }))
    }

    /// Ajoute le contenu d'un fichier exporté. En cas d'erreur, rien n'est modifié.
    pub fn import_backup(&mut self, text: &str) -> Result<ImportSummary> {
        let text = text.trim_start_matches('\u{feff}');
        let header: Header = serde_json::from_str(text).map_err(|_| Error::InvalidBackup)?;
        if header.app != APP {
            return Err(Error::InvalidBackup);
        }
        if header.version > VERSION {
            return Err(Error::NewerBackup);
        }
        let mut backup: Backup = serde_json::from_str(text).map_err(|_| Error::InvalidBackup)?;
        check(&mut backup).ok_or(Error::InvalidBackup)?;

        let mut summary = ImportSummary::default();
        let tx = self.conn.transaction()?;
        let live: HashSet<String> = tx
            .prepare("SELECT id FROM lists WHERE deleted_at IS NULL")?
            .query_map([], |r| r.get(0))?
            .collect::<rusqlite::Result<_>>()?;
        for list in &backup.lists {
            summary.lists += import_list(&tx, list, !live.contains(&list.id))?;
        }
        for item in &backup.items {
            summary.items += import_item(&tx, item, !live.contains(&item.list_id))?;
        }
        for reminder in &backup.reminders {
            summary.reminders += import_reminder(&tx, reminder, !live.contains(&reminder.list_id))?;
        }
        // Un réglage déjà choisi sur ce téléphone est gardé.
        if let Some(minutes) = backup.day_start {
            tx.execute("INSERT OR IGNORE INTO settings (key, value) VALUES ('day_start', ?1)", [minutes])?;
        }
        if let Some(theme) = &backup.theme {
            tx.execute("INSERT OR IGNORE INTO settings (key, value) VALUES ('theme', ?1)", [theme])?;
        }
        if let Some(game) = &backup.game {
            // Mélanger deux parties fausserait le solde.
            summary.game = tx.query_row("SELECT NOT EXISTS (SELECT 1 FROM game_points)", [], |r| r.get(0))?;
            if summary.game {
                import_game(&tx, game)?;
            }
        }
        tx.commit()?;
        Ok(summary)
    }

    fn rows<T>(&self, sql: &str, read: impl FnMut(&Row) -> rusqlite::Result<T>) -> Result<Vec<T>> {
        Ok(self.conn.prepare(sql)?.query_map([], read)?.collect::<rusqlite::Result<_>>()?)
    }
}

/// `replace` : la version du fichier gagne, même si celle du téléphone est plus récente.
fn import_list(tx: &Transaction, l: &List, replace: bool) -> Result<u32> {
    Ok(tx
        .prepare_cached(
            "INSERT INTO lists (id, name, kind, color, icon, position, in_game, updated_at)
         VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8)
         ON CONFLICT (id) DO UPDATE SET
             name = excluded.name, kind = excluded.kind, color = excluded.color, icon = excluded.icon,
             position = excluded.position, in_game = excluded.in_game, updated_at = excluded.updated_at,
             deleted_at = NULL
         WHERE ?9 OR excluded.updated_at > updated_at",
        )?
        .execute(params![l.id, l.name, l.kind, l.color, l.icon, l.position, l.in_game, l.updated_at, replace])?
        as u32)
}

fn import_item(tx: &Transaction, i: &Item, replace: bool) -> Result<u32> {
    Ok(tx
        .prepare_cached(
            "INSERT INTO items (id, list_id, text, quantity, note, position, checked_at, updated_at)
         VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8)
         ON CONFLICT (id) DO UPDATE SET
             list_id = excluded.list_id, text = excluded.text, quantity = excluded.quantity, note = excluded.note,
             position = excluded.position, checked_at = excluded.checked_at, updated_at = excluded.updated_at,
             deleted_at = NULL
         WHERE ?9 OR excluded.updated_at > updated_at",
        )?
        .execute(params![
            i.id,
            i.list_id,
            i.text,
            i.quantity,
            i.note,
            i.position,
            i.checked_at,
            i.updated_at,
            replace
        ])? as u32)
}

fn import_reminder(tx: &Transaction, r: &Reminder, replace: bool) -> Result<u32> {
    if !replace {
        // Le même rappel, même supprimé, ou un autre posé depuis au même endroit.
        let newest: Option<i64> = tx
            .prepare_cached(
                "SELECT MAX(updated_at) FROM reminders
                 WHERE id = ?1 OR (list_id = ?2 AND item_id IS ?3 AND deleted_at IS NULL)",
            )?
            .query_row(params![r.id, r.list_id, r.item_id], |row| row.get(0))
            .optional()?
            .flatten();
        if newest.is_some_and(|newest| newest >= r.updated_at) {
            return Ok(0);
        }
    }
    tx.prepare_cached(
        "UPDATE reminders SET deleted_at = ?4, updated_at = ?4
         WHERE id <> ?1 AND list_id = ?2 AND item_id IS ?3 AND deleted_at IS NULL",
    )?
    .execute(params![r.id, r.list_id, r.item_id, now()])?;
    tx.prepare_cached(
        "INSERT OR REPLACE INTO reminders (id, list_id, item_id, starts_at, repeat, alarm, done_through,
                                           snoozed_occurrence, snoozed_until, created_at, updated_at)
         VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11)",
    )?
    .execute(params![
        r.id,
        r.list_id,
        r.item_id,
        r.starts_at,
        r.repeat,
        r.alarm,
        r.done_through,
        r.snoozed_occurrence,
        r.snoozed_until,
        r.created_at,
        r.updated_at
    ])?;
    Ok(1)
}

fn import_game(tx: &Transaction, game: &Game) -> Result<()> {
    put_settings(tx, &game.settings)?;
    tx.execute(
        "DELETE FROM settings WHERE key IN ('game_settled', 'game_started', 'game_study_day', 'game_bite_seen',
                                           'game_companion_name', 'game_companion_color')",
        [],
    )?;
    for (key, date) in &game.dates {
        put(tx, key, date)?;
    }
    for (key, value) in [("game_companion_name", &game.companion_name), ("game_companion_color", &game.companion_color)]
    {
        if let Some(value) = value {
            put(tx, key, value)?;
        }
    }
    for p in &game.points {
        tx.execute(
            "INSERT OR IGNORE INTO game_points (kind, source, target_id, amount, at, needed)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6)",
            params![p.kind, p.source, p.target_id, p.amount, p.at, p.needed],
        )?;
    }
    tx.execute("UPDATE rewards SET deleted_at = ?1, updated_at = ?1 WHERE deleted_at IS NULL", [now()])?;
    for p in &game.prizes {
        tx.execute(
            "INSERT OR REPLACE INTO rewards (id, name, cost, updated_at) VALUES (?1, ?2, ?3, ?4)",
            params![p.id, p.name, p.cost, p.updated_at],
        )?;
    }
    Ok(())
}

/// Un fichier abîmé ou modifié à la main ne doit jamais rendre la base illisible.
fn check(backup: &mut Backup) -> Option<()> {
    let lists: HashSet<&str> = backup.lists.iter().map(|l| l.id.as_str()).collect();
    for l in &backup.lists {
        uuid(&l.id)?;
        required(&l.name).ok()?;
        ListKind::parse(&l.kind)?;
        time(l.updated_at)?;
    }
    let mut items = HashMap::new();
    for i in &backup.items {
        uuid(&i.id)?;
        required(&i.text).ok()?;
        lists.get(i.list_id.as_str())?;
        time(i.updated_at)?;
        i.checked_at.map_or(Some(()), time)?;
        items.insert(i.id.as_str(), i.list_id.as_str());
    }
    for r in &mut backup.reminders {
        uuid(&r.id)?;
        lists.get(r.list_id.as_str())?;
        if let Some(item) = &r.item_id
            && items.get(item.as_str()) != Some(&r.list_id.as_str())
        {
            return None;
        }
        r.repeat = Repeat::decode(&r.repeat)?.encode();
        r.starts_at = parse(&r.starts_at).ok()?.to_string();
        for occurrence in [&mut r.done_through, &mut r.snoozed_occurrence].into_iter().flatten() {
            *occurrence = parse(occurrence).ok()?.to_string();
        }
        r.snoozed_until.map_or(Some(()), time)?;
        time(r.created_at)?;
        time(r.updated_at)?;
    }
    if backup.day_start.is_some_and(|minutes| minutes >= 24 * 60) {
        return None;
    }
    if let Some(theme) = &backup.theme {
        Theme::parse(theme)?;
    }
    if let Some(game) = &backup.game {
        valid_settings(&game.settings).ok()?;
        let (name, color) = (game.companion_name.as_deref(), game.companion_color.as_deref());
        valid_companion(name.unwrap_or(""), color.unwrap_or("blue")).ok()?;
        for (key, value) in &game.dates {
            GAME_DATES.contains(&key.as_str()).then_some(())?;
            date(value)?;
        }
        for p in &game.points {
            match p.kind.as_str() {
                "boss" | "bite" | "treasure" | "shield" | "potion" => date(&p.source)?,
                "step" | "guardian" | "focus" => {
                    (p.source.parse::<u64>().ok()?.to_string() == p.source).then_some(())?
                }
                "gear" => is_gear(&p.source).then_some(())?,
                "task" | "reward" => {}
                _ => return None,
            }
            (-10_000..=10_000).contains(&p.amount).then_some(())?;
            time(p.at)?;
        }
        for p in &game.prizes {
            uuid(&p.id)?;
            required(&p.name).ok()?;
            valid_cost(p.cost).ok()?;
            time(p.updated_at)?;
        }
    }
    Some(())
}

fn uuid(id: &str) -> Option<()> {
    (Uuid::parse_str(id).ok()?.to_string() == id).then_some(())
}

/// Entre 2000 et 2200, pour que tous les calculs de dates restent possibles.
fn time(millis: i64) -> Option<()> {
    (946_684_800_000..7_258_118_400_000).contains(&millis).then_some(())
}

fn date(text: &str) -> Option<()> {
    let date: Date = text.parse().ok()?;
    ((2000..2200).contains(&date.year()) && date.to_string() == text).then_some(())
}
