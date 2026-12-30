use jiff::{Timestamp, civil::DateTime, tz::TimeZone};
use rusqlite::{OptionalExtension, Row, params};

use crate::{
    Error, Repeat, Result, Store, game,
    store::{changed, new_id, now},
};

/// Rappel posé sur une liste entière, ou sur un de ses éléments.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Reminder {
    pub id: String,
    pub list_id: String,
    pub item_id: Option<String>,
    /// Première échéance en heure locale, par exemple `2027-01-04T07:00:00`.
    pub starts_at: String,
    pub repeat: Repeat,
    /// Sonne comme un réveil, même en silencieux, au lieu d'une simple notification.
    pub alarm: bool,
}

/// Alerte à programmer dans le système.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Alert {
    pub reminder_id: String,
    pub list_id: String,
    pub item_id: Option<String>,
    /// Échéance concernée, à renvoyer telle quelle à `complete` ou `snooze`.
    pub occurrence: String,
    pub at_millis: i64,
    pub list_name: String,
    pub item_text: Option<String>,
    /// Sonne comme un réveil, même en silencieux, au lieu d'une simple notification.
    pub alarm: bool,
}

const COLUMNS: &str = "SELECT id, list_id, item_id, starts_at, repeat, alarm FROM reminders WHERE deleted_at IS NULL";

struct Pending {
    alert: Alert,
    /// Élément coché, ou routine entièrement cochée.
    done: bool,
    routine: bool,
    created_at: Timestamp,
    starts_at: DateTime,
    repeat: Repeat,
    done_through: Option<DateTime>,
    snooze: Option<(String, i64)>,
}

impl Store {
    pub fn reminder(&self, list_id: &str, item_id: Option<&str>) -> Result<Option<Reminder>> {
        let sql = format!("{COLUMNS} AND list_id = ?1 AND item_id IS ?2");
        Ok(self.conn.prepare_cached(&sql)?.query_row(params![list_id, item_id], read_reminder).optional()?)
    }

    /// Pose ou remplace le rappel d'une liste ou d'un élément.
    pub fn set_reminder(
        &mut self,
        list_id: &str,
        item_id: Option<&str>,
        starts_at: &str,
        repeat: Repeat,
        alarm: bool,
    ) -> Result<Reminder> {
        self.summary(list_id)?;
        if let Some(item_id) = item_id
            && self.item(item_id)?.list_id != list_id
        {
            return Err(Error::NotFound);
        }
        let starts_at = parse(starts_at)?;
        let repeat = repeat.normalized().ok_or(Error::InvalidReminder)?;
        let reminder = Reminder {
            id: new_id(),
            list_id: list_id.into(),
            item_id: item_id.map(Into::into),
            starts_at: starts_at.to_string(),
            repeat,
            alarm,
        };
        let now = now();
        let tx = self.conn.transaction()?;
        tx.execute(
            "UPDATE reminders SET deleted_at = ?3, updated_at = ?3
             WHERE list_id = ?1 AND item_id IS ?2 AND deleted_at IS NULL",
            params![list_id, item_id, now],
        )?;
        tx.execute(
            "INSERT INTO reminders (id, list_id, item_id, starts_at, repeat, alarm, created_at, updated_at)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?7)",
            params![reminder.id, list_id, item_id, reminder.starts_at, reminder.repeat.encode(), alarm, now],
        )?;
        tx.commit()?;
        Ok(reminder)
    }

    pub fn remove_reminder(&mut self, id: &str) -> Result<()> {
        changed(self.conn.execute(
            "UPDATE reminders SET deleted_at = ?2, updated_at = ?2 WHERE id = ?1 AND deleted_at IS NULL",
            params![id, now()],
        )?)
    }

    /// Prochaines alertes après `now_millis`, de la plus proche à la plus lointaine.
    /// Un élément coché n'en a pas. Dans une routine, il en a de nouveau après la remise à zéro.
    pub fn upcoming_alerts(&self, time_zone: &str, now_millis: i64, limit: u32) -> Result<Vec<Alert>> {
        let mut alerts = self.alerts(None, time_zone, now_millis, limit as usize, i64::MAX)?;
        alerts.truncate(limit as usize);
        Ok(alerts)
    }

    /// La prochaine alerte de chaque rappel d'une liste, éléments compris.
    pub fn next_alerts(&self, list_id: &str, time_zone: &str, now_millis: i64) -> Result<Vec<Alert>> {
        let mut alerts = self.alerts(Some(list_id), time_zone, now_millis, 1, i64::MAX)?;
        let mut seen = std::collections::HashSet::new();
        alerts.retain(|alert| seen.insert(alert.reminder_id.clone()));
        Ok(alerts)
    }

    /// Alertes avant `end_millis`, triées par date, avec au plus `per_reminder` échéances par rappel, sans compter un report.
    pub(crate) fn alerts(
        &self,
        list_id: Option<&str>,
        time_zone: &str,
        now_millis: i64,
        per_reminder: usize,
        end_millis: i64,
    ) -> Result<Vec<Alert>> {
        let (tz, now) = clock(time_zone, now_millis)?;
        let day = self.day(&tz, now)?;
        // La veille : au changement d'heure, une heure locale passée peut correspondre à un instant à venir.
        let yesterday = tz.to_datetime(now).checked_sub(jiff::Span::new().days(1)).ok();

        let mut alerts = Vec::new();
        for Pending { alert, done, routine, starts_at, repeat, done_through, snooze, .. } in self.pending(list_id)? {
            let mut after = done_through.max(yesterday);
            if done {
                // Une routine cochée sonnera de nouveau après sa remise à zéro.
                let reset = if routine { self.resets(&alert.list_id, &day)?.next } else { None };
                let Some(reset) = reset.and_then(|r| r.checked_sub(jiff::Span::new().seconds(1)).ok()) else {
                    continue;
                };
                after = after.max(Some(reset));
            } else if let Some((occurrence, at_millis)) = snooze
                && (now_millis + 1..end_millis).contains(&at_millis)
            {
                alerts.push(Alert { occurrence, at_millis, ..alert.clone() });
            }
            let mut found = 0;
            while found < per_reminder
                && let Some(next) = repeat.next(starts_at, after)
            {
                after = Some(next);
                let Ok(at) = tz.to_timestamp(next) else { break };
                if at.as_millisecond() >= end_millis {
                    break;
                }
                if at > now {
                    found += 1;
                    alerts.push(alert_at(&alert, next, at));
                }
            }
        }
        sort(&mut alerts);
        Ok(alerts)
    }

    /// Dernière échéance passée de chaque rappel, si elle n'est ni faite ni reportée à plus tard.
    pub(crate) fn late_alerts(&self, tz: &TimeZone, now: Timestamp) -> Result<Vec<Alert>> {
        let mut alerts = Vec::new();
        for Pending { alert, done, created_at, starts_at, repeat, done_through, snooze, .. } in self.pending(None)? {
            if done {
                continue;
            }
            let last = repeat
                .last(starts_at, tz.to_datetime(now))
                .filter(|last| done_through.is_none_or(|through| *last > through))
                .and_then(|last| Some((last, tz.to_timestamp(last).ok()?)))
                .filter(|(_, at)| *at <= now && *at >= created_at);
            match (last, snooze) {
                (Some((last, at)), _) => alerts.push(alert_at(&alert, last, at)),
                (None, Some((occurrence, at_millis))) if at_millis <= now.as_millisecond() => {
                    alerts.push(Alert { occurrence, at_millis, ..alert });
                }
                _ => {}
            }
        }
        sort(&mut alerts);
        Ok(alerts)
    }

    fn pending(&self, list_id: Option<&str>) -> Result<Vec<Pending>> {
        let mut stmt = self.conn.prepare_cached(
            "SELECT r.id, r.list_id, r.item_id, l.name, i.text, r.starts_at, r.repeat,
                    r.done_through, r.snoozed_occurrence, r.snoozed_until, r.created_at, l.kind = 'routine',
                    CASE WHEN r.item_id IS NOT NULL THEN i.checked_at IS NOT NULL
                         ELSE l.kind = 'routine' AND (
                             SELECT COUNT(*) > 0 AND COUNT(*) = COUNT(checked_at) FROM items
                             WHERE list_id = l.id AND deleted_at IS NULL)
                    END,
                    r.alarm
             FROM reminders r
             JOIN lists l ON l.id = r.list_id AND l.deleted_at IS NULL
             LEFT JOIN items i ON i.id = r.item_id
             WHERE r.deleted_at IS NULL AND (?1 IS NULL OR r.list_id = ?1)
               AND (r.item_id IS NULL OR i.deleted_at IS NULL)",
        )?;
        let pending = stmt.query_map([list_id], read_pending)?.collect::<rusqlite::Result<_>>()?;
        Ok(pending)
    }

    /// « Fait » : l'échéance ne sonnera plus. L'élément visé est aussi coché, sauf si son rappel
    /// se répète hors d'une routine : rien ne le décocherait pour la fois suivante.
    pub fn complete_occurrence(&mut self, reminder_id: &str, occurrence: &str) -> Result<()> {
        let occurrence = parse(occurrence)?.to_string();
        let now = now();
        let tx = self.conn.transaction()?;
        changed(tx.execute(
            "UPDATE reminders SET
                 done_through = MAX(COALESCE(done_through, ''), ?2),
                 snoozed_until = CASE WHEN snoozed_occurrence > ?2 THEN snoozed_until END,
                 snoozed_occurrence = CASE WHEN snoozed_occurrence > ?2 THEN snoozed_occurrence END,
                 updated_at = ?3
             WHERE id = ?1 AND deleted_at IS NULL",
            params![reminder_id, occurrence, now],
        )?)?;
        // Un élément déjà coché a déjà rapporté ses points.
        let already_checked: bool = tx.query_row(
            "SELECT EXISTS (SELECT 1 FROM reminders r JOIN items i ON i.id = r.item_id
                            WHERE r.id = ?1 AND i.checked_at IS NOT NULL)",
            [reminder_id],
            |r| r.get(0),
        )?;
        let checked: Option<String> = tx
            .query_row(
                "UPDATE items SET checked_at = ?2, updated_at = ?2
             WHERE checked_at IS NULL AND deleted_at IS NULL
               AND id = (SELECT item_id FROM reminders WHERE id = ?1)
               AND (list_id IN (SELECT id FROM lists WHERE kind = 'routine')
                    OR EXISTS (SELECT 1 FROM reminders WHERE id = ?1 AND repeat = 'never'))
             RETURNING id",
                params![reminder_id, now],
                |r| r.get(0),
            )
            .optional()?;
        match checked {
            Some(item_id) => game::item_checked(&tx, &item_id, now)?,
            None if !already_checked => game::occurrence_done(&tx, reminder_id, &occurrence, now)?,
            None => {}
        }
        tx.commit()?;
        Ok(())
    }

    /// « Plus tard » : la même échéance sonnera de nouveau à `until_millis`.
    pub fn snooze_occurrence(&mut self, reminder_id: &str, occurrence: &str, until_millis: i64) -> Result<()> {
        let occurrence = parse(occurrence)?.to_string();
        changed(self.conn.execute(
            "UPDATE reminders SET
                 done_through = MAX(COALESCE(done_through, ''), ?2),
                 snoozed_occurrence = ?2, snoozed_until = ?3, updated_at = ?4
             WHERE id = ?1 AND deleted_at IS NULL",
            params![reminder_id, occurrence, until_millis, now()],
        )?)
    }
}

pub(crate) fn clock(time_zone: &str, now_millis: i64) -> Result<(TimeZone, Timestamp)> {
    let tz = TimeZone::get(time_zone).map_err(|_| Error::InvalidReminder)?;
    let now = Timestamp::from_millisecond(now_millis).map_err(|_| Error::InvalidReminder)?;
    Ok((tz, now))
}

fn alert_at(alert: &Alert, occurrence: DateTime, at: Timestamp) -> Alert {
    Alert { occurrence: occurrence.to_string(), at_millis: at.as_millisecond(), ..alert.clone() }
}

fn sort(alerts: &mut [Alert]) {
    alerts.sort_by(|a, b| (a.at_millis, &a.reminder_id).cmp(&(b.at_millis, &b.reminder_id)));
}

/// À la minute près, pour que les échéances se comparent comme du texte.
pub(crate) fn parse(text: &str) -> Result<DateTime> {
    let parsed: DateTime = text.parse().map_err(|_| Error::InvalidReminder)?;
    parsed.with().second(0).subsec_nanosecond(0).build().map_err(|_| Error::InvalidReminder)
}

pub(crate) fn parse_stored(text: String) -> rusqlite::Result<DateTime> {
    parse(&text).map_err(|_| rusqlite::Error::InvalidQuery)
}

fn read_reminder(row: &Row) -> rusqlite::Result<Reminder> {
    Ok(Reminder {
        id: row.get(0)?,
        list_id: row.get(1)?,
        item_id: row.get(2)?,
        starts_at: row.get(3)?,
        repeat: read_repeat(row, 4)?,
        alarm: row.get(5)?,
    })
}

fn read_pending(row: &Row) -> rusqlite::Result<Pending> {
    let starts_at: String = row.get(5)?;
    let done_through: Option<String> = row.get(7)?;
    let occurrence: Option<String> = row.get(8)?;
    let until: Option<i64> = row.get(9)?;
    Ok(Pending {
        alert: Alert {
            reminder_id: row.get(0)?,
            list_id: row.get(1)?,
            item_id: row.get(2)?,
            occurrence: String::new(),
            at_millis: 0,
            list_name: row.get(3)?,
            item_text: row.get(4)?,
            alarm: row.get(13)?,
        },
        done: row.get(12)?,
        routine: row.get(11)?,
        created_at: Timestamp::from_millisecond(row.get(10)?).map_err(|_| rusqlite::Error::InvalidQuery)?,
        starts_at: parse_stored(starts_at)?,
        repeat: read_repeat(row, 6)?,
        done_through: done_through.map(parse_stored).transpose()?,
        snooze: occurrence.zip(until),
    })
}

pub(crate) fn read_repeat(row: &Row, index: usize) -> rusqlite::Result<Repeat> {
    let text: String = row.get(index)?;
    Repeat::decode(&text).ok_or(rusqlite::Error::InvalidQuery)
}
