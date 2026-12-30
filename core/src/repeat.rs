use jiff::{
    ToSpan,
    civil::{DateTime, Weekday},
};

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Repeat {
    Never,
    /// Tous les N jours, comptés depuis la première date.
    Days(u32),
    /// Jours de la semaine, de 1 (lundi) à 7 (dimanche).
    Weekdays(Vec<u8>),
    /// Chaque mois au même jour, ou le dernier jour des mois trop courts.
    Monthly,
}

impl Repeat {
    /// Trie et vérifie la règle.
    pub(crate) fn normalized(mut self) -> Option<Self> {
        match &mut self {
            Self::Days(n) if !(1..=3650).contains(n) => return None,
            Self::Weekdays(days) => {
                days.sort_unstable();
                days.dedup();
                if days.is_empty() || days.iter().any(|d| !(1..=7).contains(d)) {
                    return None;
                }
            }
            _ => {}
        }
        Some(self)
    }

    pub(crate) fn encode(&self) -> String {
        match self {
            Self::Never => "never".into(),
            Self::Days(n) => format!("days:{n}"),
            Self::Weekdays(days) => {
                format!("weekdays:{}", days.iter().map(u8::to_string).collect::<Vec<_>>().join(","))
            }
            Self::Monthly => "monthly".into(),
        }
    }

    pub(crate) fn decode(text: &str) -> Option<Self> {
        match text.split_once(':') {
            None if text == "never" => Some(Self::Never),
            None if text == "monthly" => Some(Self::Monthly),
            Some(("days", n)) => Self::Days(n.parse().ok()?).normalized(),
            Some(("weekdays", days)) => {
                Self::Weekdays(days.split(',').map(str::parse).collect::<Result<_, _>>().ok()?).normalized()
            }
            _ => None,
        }
    }

    /// Première échéance strictement après `after`, ou la toute première si `after` est absent.
    pub(crate) fn next(&self, start: DateTime, after: Option<DateTime>) -> Option<DateTime> {
        let from = match after {
            Some(after) if after >= start => after,
            _ if !matches!(self, Self::Weekdays(_)) => return Some(start),
            // Le premier jour choisi peut tomber après la date de départ.
            _ => start.checked_sub(1.second()).ok()?,
        };
        match self {
            Self::Never => None,
            Self::Days(n) => {
                let n = i64::from(*n);
                let elapsed = i64::from((from.date() - start.date()).get_days());
                let next = start.checked_add((elapsed / n * n).days()).ok()?;
                if next > from { Some(next) } else { next.checked_add(n.days()).ok() }
            }
            Self::Weekdays(days) => (0..=7)
                .filter_map(|offset| from.date().checked_add(offset.days()).ok())
                .filter(|date| days.contains(&iso_number(date.weekday())))
                .map(|date| date.to_datetime(start.time()))
                .find(|next| *next > from),
            Self::Monthly => {
                let months = i64::from(from.year() - start.year()) * 12 + i64::from(from.month() - start.month());
                (months..=months + 1).filter_map(|m| start.checked_add(m.months()).ok()).find(|next| *next > from)
            }
        }
    }

    /// Dernière échéance au plus tard à `until`.
    pub(crate) fn last(&self, start: DateTime, until: DateTime) -> Option<DateTime> {
        if until < start {
            return None;
        }
        match self {
            Self::Never => Some(start),
            Self::Days(n) => {
                let n = i64::from(*n);
                let elapsed = i64::from((until.date() - start.date()).get_days());
                let last = start.checked_add((elapsed / n * n).days()).ok()?;
                if last <= until { Some(last) } else { last.checked_sub(n.days()).ok() }
            }
            Self::Weekdays(days) => (0..=7)
                .filter_map(|offset| until.date().checked_sub(offset.days()).ok())
                .filter(|date| days.contains(&iso_number(date.weekday())))
                .map(|date| date.to_datetime(start.time()))
                .find(|last| (start..=until).contains(last)),
            Self::Monthly => {
                let months = i64::from(until.year() - start.year()) * 12 + i64::from(until.month() - start.month());
                [months, months - 1]
                    .into_iter()
                    .filter_map(|m| start.checked_add(m.months()).ok())
                    .find(|last| *last <= until)
            }
        }
    }
}

fn iso_number(day: Weekday) -> u8 {
    day.to_monday_one_offset() as u8
}
