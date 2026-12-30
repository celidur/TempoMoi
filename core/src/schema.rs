use rusqlite::Connection;

/// Chaque entrée fait passer la base d'une version à la suivante.
/// Ne jamais modifier une entrée déjà publiée : en ajouter une.
const MIGRATIONS: &[&str] = &[
    "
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
",
    "
CREATE TABLE reminders (
    id                 TEXT PRIMARY KEY,
    list_id            TEXT NOT NULL REFERENCES lists(id),
    item_id            TEXT REFERENCES items(id),
    starts_at          TEXT NOT NULL,
    repeat             TEXT NOT NULL,
    done_through       TEXT,
    snoozed_occurrence TEXT,
    snoozed_until      INTEGER,
    updated_at         INTEGER NOT NULL,
    deleted_at         INTEGER
) STRICT;

CREATE UNIQUE INDEX reminders_by_target ON reminders(list_id, COALESCE(item_id, '')) WHERE deleted_at IS NULL;
",
    "
CREATE TABLE settings (
    key   TEXT PRIMARY KEY,
    value ANY NOT NULL
) STRICT;

ALTER TABLE reminders ADD COLUMN created_at INTEGER NOT NULL DEFAULT 0;
UPDATE reminders SET created_at = updated_at;
",
    "
CREATE TABLE game_points (
    kind      TEXT NOT NULL,
    source    TEXT NOT NULL,
    target_id TEXT,
    amount    INTEGER NOT NULL,
    at        INTEGER NOT NULL,
    needed    INTEGER,
    PRIMARY KEY (kind, source)
) STRICT;

CREATE INDEX game_points_by_date ON game_points(kind, at);

CREATE TABLE rewards (
    id         TEXT PRIMARY KEY,
    name       TEXT NOT NULL,
    cost       INTEGER NOT NULL,
    updated_at INTEGER NOT NULL,
    deleted_at INTEGER
) STRICT;

ALTER TABLE lists ADD COLUMN in_game INTEGER;
",
    "
ALTER TABLE reminders ADD COLUMN alarm INTEGER NOT NULL DEFAULT 0;
",
];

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
