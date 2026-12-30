use std::path::Path;

use jiff::Timestamp;
use rusqlite::{Connection, OptionalExtension, Row, params, types::FromSql};
use uuid::Uuid;

use crate::{Item, ListDetail, ListKind, ListSummary, Theme, game, schema};

#[derive(Debug, thiserror::Error)]
pub enum Error {
    #[error("élément introuvable")]
    NotFound,
    #[error("le texte est vide")]
    EmptyText,
    #[error("date, heure ou répétition invalide")]
    InvalidReminder,
    #[error("action impossible dans le jeu")]
    InvalidGame,
    #[error("pas assez de points")]
    NotEnoughPoints,
    #[error("ce fichier n'est pas une sauvegarde valide")]
    InvalidBackup,
    #[error("ce fichier vient d'une version plus récente de l'app")]
    NewerBackup,
    #[error("base de données : {0}")]
    Database(#[from] rusqlite::Error),
}

pub type Result<T> = std::result::Result<T, Error>;

pub struct Store {
    pub(crate) conn: Connection,
}

const LIST_COLUMNS: &str = "
    SELECT l.id, l.name, l.kind, l.color, l.icon,
           COUNT(i.id), COUNT(i.checked_at)
    FROM lists l LEFT JOIN items i ON i.list_id = l.id AND i.deleted_at IS NULL
    WHERE l.deleted_at IS NULL";

const OPEN_ITEMS: &str = "SELECT id FROM items
    WHERE list_id = ?1 AND deleted_at IS NULL AND checked_at IS NULL ORDER BY position, id";

const LIVE_LISTS: &str = "SELECT id FROM lists WHERE deleted_at IS NULL ORDER BY position, id";

impl Store {
    pub fn open(path: impl AsRef<Path>) -> Result<Self> {
        Self::prepare(Connection::open(path)?)
    }

    pub fn open_in_memory() -> Result<Self> {
        Self::prepare(Connection::open_in_memory()?)
    }

    fn prepare(mut conn: Connection) -> Result<Self> {
        conn.pragma_update(None, "journal_mode", "WAL")?;
        conn.pragma_update(None, "foreign_keys", true)?;
        schema::migrate(&mut conn)?;
        Ok(Self { conn })
    }

    // Listes

    pub fn lists(&self) -> Result<Vec<ListSummary>> {
        let sql = format!("{LIST_COLUMNS} GROUP BY l.id ORDER BY l.position, l.id");
        let mut stmt = self.conn.prepare_cached(&sql)?;
        let lists = stmt.query_map([], read_list)?.collect::<rusqlite::Result<_>>()?;
        Ok(lists)
    }

    pub fn list(&self, id: &str) -> Result<ListDetail> {
        let list = self.summary(id)?;
        let mut stmt = self.conn.prepare_cached(
            "SELECT id, list_id, text, quantity, note, checked_at IS NOT NULL FROM items
             WHERE list_id = ?1 AND deleted_at IS NULL
             ORDER BY checked_at IS NOT NULL, checked_at DESC, position, id",
        )?;
        let items = stmt.query_map([id], read_item)?.collect::<rusqlite::Result<_>>()?;
        Ok(ListDetail { list, items })
    }

    pub fn create_list(&mut self, name: &str, kind: ListKind, color: &str, icon: &str) -> Result<ListSummary> {
        let name = required(name)?;
        let id = new_id();
        self.conn.execute(
            "INSERT INTO lists (id, name, kind, color, icon, position, updated_at)
             VALUES (?1, ?2, ?3, ?4, ?5, (SELECT COALESCE(MAX(position) + 1, 0) FROM lists), ?6)",
            params![id, name, kind.as_str(), color, icon, now()],
        )?;
        self.summary(&id)
    }

    pub fn update_list(&mut self, id: &str, name: &str, color: &str, icon: &str) -> Result<ListSummary> {
        let name = required(name)?;
        changed(self.conn.execute(
            "UPDATE lists SET name = ?2, color = ?3, icon = ?4, updated_at = ?5
             WHERE id = ?1 AND deleted_at IS NULL",
            params![id, name, color, icon, now()],
        )?)?;
        self.summary(id)
    }

    pub fn delete_list(&mut self, id: &str) -> Result<()> {
        self.set_deleted("lists", id, true)
    }

    pub fn restore_list(&mut self, id: &str) -> Result<()> {
        self.set_deleted("lists", id, false)
    }

    pub fn move_list(&mut self, id: &str, to_index: u32) -> Result<()> {
        self.reorder("lists", LIVE_LISTS, None, id, to_index)
    }

    // Éléments

    pub fn add_item(&mut self, list_id: &str, text: &str, quantity: Option<&str>) -> Result<Item> {
        let text = required(text)?;
        self.summary(list_id)?;
        let id = new_id();
        self.conn.execute(
            "INSERT INTO items (id, list_id, text, quantity, position, updated_at)
             VALUES (?1, ?2, ?3, ?4,
                     (SELECT COALESCE(MAX(position) + 1, 0) FROM items WHERE list_id = ?2), ?5)",
            params![id, list_id, text, optional(quantity), now()],
        )?;
        self.item(&id)
    }

    pub fn update_item(&mut self, id: &str, text: &str, quantity: Option<&str>, note: Option<&str>) -> Result<Item> {
        let text = required(text)?;
        changed(self.conn.execute(
            "UPDATE items SET text = ?2, quantity = ?3, note = ?4, updated_at = ?5
             WHERE id = ?1 AND deleted_at IS NULL",
            params![id, text, optional(quantity), optional(note), now()],
        )?)?;
        self.item(id)
    }

    pub fn set_checked(&mut self, id: &str, checked: bool) -> Result<()> {
        if self.item(id)?.checked == checked {
            return Ok(());
        }
        let now = now();
        let tx = self.conn.transaction()?;
        if !checked {
            game::item_unchecked(&tx, id)?;
        }
        tx.execute(
            "UPDATE items SET checked_at = ?2, updated_at = ?3 WHERE id = ?1",
            params![id, checked.then_some(now), now],
        )?;
        if checked {
            game::item_checked(&tx, id, now)?;
        }
        tx.commit()?;
        Ok(())
    }

    pub fn delete_item(&mut self, id: &str) -> Result<()> {
        self.set_deleted("items", id, true)
    }

    pub fn restore_item(&mut self, id: &str) -> Result<()> {
        self.set_deleted("items", id, false)
    }

    /// Efface les éléments cochés et renvoie leurs identifiants, pour pouvoir annuler.
    pub fn clear_checked(&mut self, list_id: &str) -> Result<Vec<String>> {
        self.summary(list_id)?;
        let mut stmt = self.conn.prepare_cached(
            "UPDATE items SET deleted_at = ?2, updated_at = ?2
             WHERE list_id = ?1 AND deleted_at IS NULL AND checked_at IS NOT NULL
             RETURNING id",
        )?;
        let ids = stmt.query_map(params![list_id, now()], |r| r.get(0))?.collect::<rusqlite::Result<_>>()?;
        Ok(ids)
    }

    /// Déplace un élément non coché à `to_index` parmi les éléments non cochés.
    pub fn move_item(&mut self, id: &str, to_index: u32) -> Result<()> {
        let list_id = self.item(id)?.list_id;
        self.reorder("items", OPEN_ITEMS, Some(&list_id), id, to_index)
    }

    // Réglages

    pub fn theme(&self) -> Result<Theme> {
        Ok(self.setting::<String>("theme")?.as_deref().and_then(Theme::parse).unwrap_or(Theme::System))
    }

    pub fn set_theme(&mut self, theme: Theme) -> Result<()> {
        put(&self.conn, "theme", theme.as_str())
    }

    // Outils internes

    pub(crate) fn setting<T: FromSql>(&self, key: &str) -> Result<Option<T>> {
        Ok(self
            .conn
            .prepare_cached("SELECT value FROM settings WHERE key = ?1")?
            .query_row([key], |r| r.get(0))
            .optional()?)
    }

    pub(crate) fn summary(&self, id: &str) -> Result<ListSummary> {
        let sql = format!("{LIST_COLUMNS} AND l.id = ?1 GROUP BY l.id");
        self.conn.prepare_cached(&sql)?.query_row([id], read_list).optional()?.ok_or(Error::NotFound)
    }

    pub(crate) fn item(&self, id: &str) -> Result<Item> {
        self.conn
            .prepare_cached(
                "SELECT id, list_id, text, quantity, note, checked_at IS NOT NULL FROM items
                 WHERE id = ?1 AND deleted_at IS NULL",
            )?
            .query_row([id], read_item)
            .optional()?
            .ok_or(Error::NotFound)
    }

    pub(crate) fn set_deleted(&mut self, table: &'static str, id: &str, deleted: bool) -> Result<()> {
        let now = now();
        let sql = format!(
            "UPDATE {table} SET deleted_at = ?2, updated_at = ?3
             WHERE id = ?1 AND (deleted_at IS NULL) = ?4"
        );
        changed(self.conn.execute(&sql, params![id, deleted.then_some(now), now, deleted])?)
    }

    fn reorder(
        &mut self,
        table: &'static str,
        select: &'static str,
        scope: Option<&str>,
        id: &str,
        to_index: u32,
    ) -> Result<()> {
        let tx = self.conn.transaction()?;
        let mut ids: Vec<String> = {
            let mut stmt = tx.prepare(select)?;
            stmt.query_map(rusqlite::params_from_iter(scope), |r| r.get(0))?.collect::<rusqlite::Result<_>>()?
        };
        let from = ids.iter().position(|other| other == id).ok_or(Error::NotFound)?;
        let moved = ids.remove(from);
        ids.insert((to_index as usize).min(ids.len()), moved);
        {
            let mut update = tx.prepare(&format!(
                "UPDATE {table} SET position = ?2, updated_at = ?3 WHERE id = ?1 AND position <> ?2"
            ))?;
            let now = now();
            for (position, id) in ids.iter().enumerate() {
                update.execute(params![id, position as i64, now])?;
            }
        }
        tx.commit()?;
        Ok(())
    }
}

fn read_list(row: &Row) -> rusqlite::Result<ListSummary> {
    let kind: String = row.get(2)?;
    Ok(ListSummary {
        id: row.get(0)?,
        name: row.get(1)?,
        kind: ListKind::parse(&kind).ok_or(rusqlite::Error::InvalidQuery)?,
        color: row.get(3)?,
        icon: row.get(4)?,
        total: row.get(5)?,
        done: row.get(6)?,
    })
}

fn read_item(row: &Row) -> rusqlite::Result<Item> {
    Ok(Item {
        id: row.get(0)?,
        list_id: row.get(1)?,
        text: row.get(2)?,
        quantity: row.get(3)?,
        note: row.get(4)?,
        checked: row.get(5)?,
    })
}

pub(crate) fn new_id() -> String {
    Uuid::now_v7().to_string()
}

pub(crate) fn now() -> i64 {
    Timestamp::now().as_millisecond()
}

pub(crate) fn required(text: &str) -> Result<&str> {
    let text = text.trim();
    if text.is_empty() { Err(Error::EmptyText) } else { Ok(text) }
}

fn optional(text: Option<&str>) -> Option<&str> {
    text.map(str::trim).filter(|t| !t.is_empty())
}

pub(crate) fn changed(rows: usize) -> Result<()> {
    if rows == 0 { Err(Error::NotFound) } else { Ok(()) }
}

pub(crate) fn put(conn: &Connection, key: &str, value: impl rusqlite::ToSql) -> Result<()> {
    conn.execute(
        "INSERT INTO settings (key, value) VALUES (?1, ?2)
         ON CONFLICT (key) DO UPDATE SET value = excluded.value",
        params![key, value],
    )?;
    Ok(())
}
