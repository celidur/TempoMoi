use rusqlite::Connection;

/// Chaque entrée fait passer la base d'une version à la suivante.
/// Ne jamais modifier une entrée déjà publiée : en ajouter une.
const MIGRATIONS: &[&str] = &["
CREATE TABLE lists (
    id         TEXT PRIMARY KEY,
    name       TEXT NOT NULL,
    kind       TEXT NOT NULL,
    color      TEXT NOT NULL,
    icon       TEXT NOT NULL,
    position   INTEGER NOT NULL,
    updated_at INTEGER NOT NULL,
    deleted_at INTEGER
) STRICT;

CREATE TABLE items (
    id         TEXT PRIMARY KEY,
    list_id    TEXT NOT NULL REFERENCES lists(id),
    text       TEXT NOT NULL,
    quantity   TEXT,
    note       TEXT,
    position   INTEGER NOT NULL,
    checked_at INTEGER,
    updated_at INTEGER NOT NULL,
    deleted_at INTEGER
) STRICT;

CREATE INDEX items_by_list ON items(list_id, position) WHERE deleted_at IS NULL;
"];

pub(crate) fn migrate(conn: &mut Connection) -> rusqlite::Result<()> {
    let tx = conn.transaction()?;
    let current: usize =
        tx.query_row("SELECT user_version FROM pragma_user_version", [], |r| r.get::<_, u32>(0))? as usize;
    for (index, sql) in MIGRATIONS.iter().enumerate().skip(current) {
        tx.execute_batch(sql)?;
        tx.pragma_update(None, "user_version", index as u32 + 1)?;
    }
    tx.commit()
}
