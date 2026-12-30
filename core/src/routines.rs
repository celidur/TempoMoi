use jiff::{Span, Timestamp, ToSpan, civil::DateTime, tz::TimeZone};
use rusqlite::{OptionalExtension, params};

use crate::{
    Alert, Error, ListKind, ListSummary, Repeat, Result, Store,
    reminders::{clock, parse_stored, read_repeat},
    store::{new_id, now, required},
};

const DEFAULT_DAY_START: u32 = 4 * 60;

/// Ce qu'il y a à faire dans la journée en cours.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Today {
    /// Rappels passés et pas encore faits, avec la dernière échéance de chacun.
    pub late: Vec<Alert>,
    /// Rappels qui sonneront avant la fin de la journée.
    pub upcoming: Vec<Alert>,
    /// Routines prévues aujourd'hui, terminées comprises.
    pub routines: Vec<ListSummary>,
}

/// Limites de la journée en cours, qui commence à l'heure choisie dans les réglages.
pub(crate) struct Day {
    pub(crate) start: DateTime,
    pub(crate) end: DateTime,
    offset: Span,
}

impl Day {
    /// Début de la journée à laquelle appartient `moment`.
    fn start_of(&self, moment: DateTime) -> Option<DateTime> {
        let shifted = moment.checked_sub(self.offset).ok()?;
        shifted.date().to_datetime(jiff::civil::Time::midnight()).checked_add(self.offset).ok()
    }
}

/// Dates de remise à zéro d'une routine.
pub(crate) struct Resets {
    last: Option<DateTime>,
    pub(crate) next: Option<DateTime>,
}

impl Store {
    /// Heure du début de journée, en minutes après minuit. 4 h par défaut.
    pub fn day_start(&self) -> Result<u32> {
        let saved = self
            .conn
            .prepare_cached("SELECT value FROM settings WHERE key = 'day_start'")?
            .query_row([], |r| r.get(0))
            .optional()?;
        Ok(saved.unwrap_or(DEFAULT_DAY_START))
    }

    pub fn set_day_start(&mut self, minutes: u32) -> Result<()> {
        if minutes >= 24 * 60 {
            return Err(Error::InvalidReminder);
        }
        self.conn.execute(
            "INSERT INTO settings (key, value) VALUES ('day_start', ?1)
             ON CONFLICT (key) DO UPDATE SET value = excluded.value",
            [minutes],
        )?;
        Ok(())
    }

    /// Crée une liste simple avec les mêmes éléments, tous à faire. Les rappels ne sont pas copiés.
    pub fn copy_list(&mut self, id: &str, name: &str) -> Result<ListSummary> {
        let source = self.list(id)?;
        let name = required(name)?;
        let copy = new_id();
        let now = now();
        let tx = self.conn.transaction()?;
        tx.execute(
            "INSERT INTO lists (id, name, kind, color, icon, position, updated_at)
             VALUES (?1, ?2, ?3, ?4, ?5, (SELECT COALESCE(MAX(position) + 1, 0) FROM lists), ?6)",
            params![copy, name, ListKind::Simple.as_str(), source.list.color, source.list.icon, now],
        )?;
        {
            // L'ordre du modèle, sans tenir compte des cases déjà cochées.
            let mut items = tx.prepare(
                "SELECT text, quantity, note FROM items
                 WHERE list_id = ?1 AND deleted_at IS NULL ORDER BY position, id",
            )?;
            let mut insert = tx.prepare(
                "INSERT INTO items (id, list_id, text, quantity, note, position, updated_at)
                 VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)",
            )?;
            let mut rows = items.query([id])?;
            let mut position = 0;
            while let Some(row) = rows.next()? {
                let (text, quantity, note): (String, Option<String>, Option<String>) =
                    (row.get(0)?, row.get(1)?, row.get(2)?);
                insert.execute(params![new_id(), copy, text, quantity, note, position, now])?;
                position += 1;
            }
        }
        tx.commit()?;
        self.summary(&copy)
    }

    /// Décoche les routines dont une nouvelle échéance a commencé. Renvoie `true` si quelque chose a changé.
    pub fn reset_routines(&mut self, time_zone: &str, now_millis: i64) -> Result<bool> {
        let (tz, now) = clock(time_zone, now_millis)?;
        let day = self.day(&tz, now)?;
        let mut changed = false;
        for list in self.routines()? {
            let Some(reset) = self.resets(&list.id, &day)?.last.and_then(|r| tz.to_timestamp(r).ok()) else {
                continue;
            };
            let stale: Vec<(String, i64)> = self
                .conn
                .prepare_cached(
                    "SELECT id, checked_at FROM items
                     WHERE list_id = ?1 AND deleted_at IS NULL AND checked_at < ?2 ORDER BY checked_at",
                )?
                .query_map(params![list.id, reset.as_millisecond()], |r| Ok((r.get(0)?, r.get(1)?)))?
                .collect::<rusqlite::Result<_>>()?;
            // Ce qui a été fait en avance ne doit pas paraître en retard une fois décoché.
            let mut done = Vec::new();
            for (id, checked_at) in &stale {
                done.push((Some(id.as_str()), self.covered_until(&list.id, &tz, *checked_at)?));
            }
            if list.done == list.total
                && let Some((_, until)) = done.last().cloned()
            {
                done.push((None, until));
            }
            let tx = self.conn.transaction()?;
            for (item_id, until) in done {
                tx.execute(
                    "UPDATE reminders SET done_through = MAX(COALESCE(done_through, ''), ?3), updated_at = ?4
                     WHERE list_id = ?1 AND item_id IS ?2 AND deleted_at IS NULL",
                    params![list.id, item_id, until, now_millis],
                )?;
            }
            for (id, _) in &stale {
                tx.execute(
                    "UPDATE items SET checked_at = NULL, updated_at = ?2 WHERE id = ?1",
                    params![id, now_millis],
                )?;
            }
            tx.commit()?;
            changed |= !stale.is_empty();
        }
        Ok(changed)
    }

    /// Appeler `reset_routines` avant, pour que les cases soient à jour.
    pub fn today(&self, time_zone: &str, now_millis: i64) -> Result<Today> {
        let (tz, now) = clock(time_zone, now_millis)?;
        let day = self.day(&tz, now)?;
        let end = tz.to_timestamp(day.end).map_err(|_| Error::InvalidReminder)?.as_millisecond();
        let mut upcoming = self.upcoming_alerts(time_zone, now_millis, 200)?;
        upcoming.retain(|alert| alert.at_millis < end);

        let mut routines = Vec::new();
        for list in self.routines()? {
            if self.resets(&list.id, &day)?.last == Some(day.start) {
                routines.push(list);
            }
        }
        Ok(Today { late: self.late_alerts(&tz, now)?, upcoming, routines })
    }

    /// Dernière minute couverte par une case cochée à `checked_at` : juste avant la remise à zéro suivante.
    fn covered_until(&self, list_id: &str, tz: &TimeZone, checked_at: i64) -> Result<String> {
        let checked_at = Timestamp::from_millisecond(checked_at).map_err(|_| Error::InvalidReminder)?;
        let day = self.day(tz, checked_at)?;
        let until = self.resets(list_id, &day)?.next.unwrap_or(day.end);
        Ok(until.checked_sub(1.minute()).map_err(|_| Error::InvalidReminder)?.to_string())
    }

    fn routines(&self) -> Result<Vec<ListSummary>> {
        Ok(self.lists()?.into_iter().filter(|list| list.kind == ListKind::Routine).collect())
    }

    pub(crate) fn day(&self, tz: &TimeZone, now: Timestamp) -> Result<Day> {
        let offset = i64::from(self.day_start()?).minutes();
        let local = tz.to_datetime(now);
        let mut day = Day { start: local, end: local, offset };
        day.start = day.start_of(local).ok_or(Error::InvalidReminder)?;
        day.end = day.start.checked_add(1.day()).map_err(|_| Error::InvalidReminder)?;
        Ok(day)
    }

    /// Une routine suit les jours de son propre rappel s'il se répète. Sinon, elle revient chaque jour.
    pub(crate) fn resets(&self, list_id: &str, day: &Day) -> Result<Resets> {
        let rule: Option<(String, Repeat)> = self
            .conn
            .prepare_cached(
                "SELECT starts_at, repeat FROM reminders
                 WHERE list_id = ?1 AND item_id IS NULL AND deleted_at IS NULL AND repeat <> 'never'",
            )?
            .query_row([list_id], |r| Ok((r.get(0)?, read_repeat(r, 1)?)))
            .optional()?;
        let Some((starts_at, repeat)) = rule else {
            return Ok(Resets { last: Some(day.start), next: Some(day.end) });
        };
        let starts_at = parse_stored(starts_at)?;
        let before_end = day.end.checked_sub(1.second()).map_err(|_| Error::InvalidReminder)?;
        Ok(Resets {
            last: repeat.last(starts_at, before_end).and_then(|o| day.start_of(o)),
            next: repeat.next(starts_at, Some(before_end)).and_then(|o| day.start_of(o)),
        })
    }
}
