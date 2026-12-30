//! Interface exposée à Swift et Kotlin. Les appels sont synchrones et rapides,
//! mais les apps doivent les lancer hors du fil d'affichage.

use std::sync::{Arc, Mutex, MutexGuard, PoisonError};

use tempomoi_core as core;

uniffi::setup_scaffolding!();

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum ListKind {
    Simple,
    Template,
    Routine,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct ListSummary {
    pub id: String,
    pub name: String,
    pub kind: ListKind,
    pub color: String,
    pub icon: String,
    pub total: u32,
    pub done: u32,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct Item {
    pub id: String,
    pub list_id: String,
    pub text: String,
    pub quantity: Option<String>,
    pub note: Option<String>,
    pub checked: bool,
}

/// Éléments à faire d'abord, puis éléments cochés.
#[derive(Debug, Clone, uniffi::Record)]
pub struct ListDetail {
    pub list: ListSummary,
    pub items: Vec<Item>,
}

#[derive(Debug, Clone, uniffi::Enum)]
pub enum Repeat {
    Never,
    /// Tous les N jours, comptés depuis la première date.
    Days {
        every: u32,
    },
    /// Jours de la semaine, de 1 (lundi) à 7 (dimanche).
    Weekdays {
        days: Vec<u8>,
    },
    /// Chaque mois au même jour, ou le dernier jour des mois trop courts.
    Monthly,
}

/// Rappel posé sur une liste entière, ou sur un de ses éléments.
#[derive(Debug, Clone, uniffi::Record)]
pub struct Reminder {
    pub id: String,
    pub list_id: String,
    pub item_id: Option<String>,
    /// Première échéance en heure locale, par exemple `2027-01-04T07:00:00`.
    pub starts_at: String,
    pub repeat: Repeat,
}

/// Alerte à programmer dans le système.
#[derive(Debug, Clone, uniffi::Record)]
pub struct Alert {
    pub reminder_id: String,
    pub list_id: String,
    pub item_id: Option<String>,
    /// Échéance concernée, à renvoyer telle quelle à `complete` ou `snooze`.
    pub occurrence: String,
    pub at_millis: i64,
    pub list_name: String,
    pub item_text: Option<String>,
}

/// Ce qu'il y a à faire dans la journée en cours.
#[derive(Debug, Clone, uniffi::Record)]
pub struct Today {
    /// Rappels passés et pas encore faits, avec la dernière échéance de chacun.
    pub late: Vec<Alert>,
    /// Rappels qui sonneront avant la fin de la journée.
    pub upcoming: Vec<Alert>,
    /// Routines prévues aujourd'hui, terminées comprises.
    pub routines: Vec<ListSummary>,
}

#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum StoreError {
    #[error("élément introuvable")]
    NotFound,
    #[error("le texte est vide")]
    EmptyText,
    #[error("date, heure ou répétition invalide")]
    InvalidReminder,
    #[error("base de données : {reason}")]
    Database { reason: String },
}

type Result<T> = std::result::Result<T, StoreError>;

#[derive(uniffi::Object)]
pub struct Store {
    inner: Mutex<core::Store>,
}

impl Store {
    fn lock(&self) -> MutexGuard<'_, core::Store> {
        self.inner.lock().unwrap_or_else(PoisonError::into_inner)
    }
}

#[uniffi::export]
impl Store {
    /// Ouvre ou crée la base au chemin donné.
    #[uniffi::constructor]
    pub fn open(path: String) -> Result<Arc<Self>> {
        Ok(Arc::new(Self { inner: Mutex::new(core::Store::open(path)?) }))
    }

    pub fn lists(&self) -> Result<Vec<ListSummary>> {
        Ok(self.lock().lists()?.into_iter().map(Into::into).collect())
    }

    pub fn list(&self, id: String) -> Result<ListDetail> {
        let detail = self.lock().list(&id)?;
        Ok(ListDetail { list: detail.list.into(), items: detail.items.into_iter().map(Into::into).collect() })
    }

    pub fn create_list(&self, name: String, kind: ListKind, color: String, icon: String) -> Result<ListSummary> {
        Ok(self.lock().create_list(&name, kind.into(), &color, &icon)?.into())
    }

    pub fn update_list(&self, id: String, name: String, color: String, icon: String) -> Result<ListSummary> {
        Ok(self.lock().update_list(&id, &name, &color, &icon)?.into())
    }

    pub fn delete_list(&self, id: String) -> Result<()> {
        Ok(self.lock().delete_list(&id)?)
    }

    pub fn restore_list(&self, id: String) -> Result<()> {
        Ok(self.lock().restore_list(&id)?)
    }

    pub fn move_list(&self, id: String, to_index: u32) -> Result<()> {
        Ok(self.lock().move_list(&id, to_index)?)
    }

    pub fn add_item(&self, list_id: String, text: String, quantity: Option<String>) -> Result<Item> {
        Ok(self.lock().add_item(&list_id, &text, quantity.as_deref())?.into())
    }

    pub fn update_item(
        &self,
        id: String,
        text: String,
        quantity: Option<String>,
        note: Option<String>,
    ) -> Result<Item> {
        Ok(self.lock().update_item(&id, &text, quantity.as_deref(), note.as_deref())?.into())
    }

    pub fn set_checked(&self, id: String, checked: bool) -> Result<()> {
        Ok(self.lock().set_checked(&id, checked)?)
    }

    pub fn delete_item(&self, id: String) -> Result<()> {
        Ok(self.lock().delete_item(&id)?)
    }

    pub fn restore_item(&self, id: String) -> Result<()> {
        Ok(self.lock().restore_item(&id)?)
    }

    /// Efface les éléments cochés et renvoie leurs identifiants, pour pouvoir annuler.
    pub fn clear_checked(&self, list_id: String) -> Result<Vec<String>> {
        Ok(self.lock().clear_checked(&list_id)?)
    }

    /// `to_index` compte seulement les éléments non cochés.
    pub fn move_item(&self, id: String, to_index: u32) -> Result<()> {
        Ok(self.lock().move_item(&id, to_index)?)
    }

    pub fn reminder(&self, list_id: String, item_id: Option<String>) -> Result<Option<Reminder>> {
        Ok(self.lock().reminder(&list_id, item_id.as_deref())?.map(Into::into))
    }

    /// Pose ou remplace le rappel d'une liste ou d'un élément. `starts_at` est en heure locale.
    pub fn set_reminder(
        &self,
        list_id: String,
        item_id: Option<String>,
        starts_at: String,
        repeat: Repeat,
    ) -> Result<Reminder> {
        Ok(self.lock().set_reminder(&list_id, item_id.as_deref(), &starts_at, repeat.into())?.into())
    }

    pub fn remove_reminder(&self, id: String) -> Result<()> {
        Ok(self.lock().remove_reminder(&id)?)
    }

    /// Prochaines alertes après `now_millis`, de la plus proche à la plus lointaine.
    /// `time_zone` est un nom IANA, par exemple `Europe/Paris`.
    pub fn upcoming_alerts(&self, time_zone: String, now_millis: i64, limit: u32) -> Result<Vec<Alert>> {
        Ok(self.lock().upcoming_alerts(&time_zone, now_millis, limit)?.into_iter().map(Into::into).collect())
    }

    /// La prochaine alerte de chaque rappel d'une liste, éléments compris.
    pub fn next_alerts(&self, list_id: String, time_zone: String, now_millis: i64) -> Result<Vec<Alert>> {
        Ok(self.lock().next_alerts(&list_id, &time_zone, now_millis)?.into_iter().map(Into::into).collect())
    }

    /// Crée une liste simple avec les mêmes éléments, tous à faire. Les rappels ne sont pas copiés.
    pub fn copy_list(&self, id: String, name: String) -> Result<ListSummary> {
        Ok(self.lock().copy_list(&id, &name)?.into())
    }

    /// Heure du début de journée, en minutes après minuit. 4 h par défaut.
    pub fn day_start(&self) -> Result<u32> {
        Ok(self.lock().day_start()?)
    }

    pub fn set_day_start(&self, minutes: u32) -> Result<()> {
        Ok(self.lock().set_day_start(minutes)?)
    }

    /// Décoche les routines dont une nouvelle échéance a commencé. Renvoie `true` si quelque chose a changé.
    pub fn reset_routines(&self, time_zone: String, now_millis: i64) -> Result<bool> {
        Ok(self.lock().reset_routines(&time_zone, now_millis)?)
    }

    /// Appeler `reset_routines` avant, pour que les cases soient à jour.
    pub fn today(&self, time_zone: String, now_millis: i64) -> Result<Today> {
        let today = self.lock().today(&time_zone, now_millis)?;
        Ok(Today {
            late: today.late.into_iter().map(Into::into).collect(),
            upcoming: today.upcoming.into_iter().map(Into::into).collect(),
            routines: today.routines.into_iter().map(Into::into).collect(),
        })
    }

    /// « Fait » : l'échéance ne sonnera plus. L'élément visé est aussi coché, sauf si son rappel
    /// se répète hors d'une routine : rien ne le décocherait pour la fois suivante.
    pub fn complete_occurrence(&self, reminder_id: String, occurrence: String) -> Result<()> {
        Ok(self.lock().complete_occurrence(&reminder_id, &occurrence)?)
    }

    /// « Plus tard » : la même échéance sonnera de nouveau à `until_millis`.
    pub fn snooze_occurrence(&self, reminder_id: String, occurrence: String, until_millis: i64) -> Result<()> {
        Ok(self.lock().snooze_occurrence(&reminder_id, &occurrence, until_millis)?)
    }
}

impl From<core::Error> for StoreError {
    fn from(error: core::Error) -> Self {
        match error {
            core::Error::NotFound => Self::NotFound,
            core::Error::EmptyText => Self::EmptyText,
            core::Error::InvalidReminder => Self::InvalidReminder,
            core::Error::Database(e) => Self::Database { reason: e.to_string() },
        }
    }
}

impl From<core::ListKind> for ListKind {
    fn from(kind: core::ListKind) -> Self {
        match kind {
            core::ListKind::Simple => Self::Simple,
            core::ListKind::Template => Self::Template,
            core::ListKind::Routine => Self::Routine,
        }
    }
}

impl From<ListKind> for core::ListKind {
    fn from(kind: ListKind) -> Self {
        match kind {
            ListKind::Simple => Self::Simple,
            ListKind::Template => Self::Template,
            ListKind::Routine => Self::Routine,
        }
    }
}

impl From<core::ListSummary> for ListSummary {
    fn from(l: core::ListSummary) -> Self {
        Self { id: l.id, name: l.name, kind: l.kind.into(), color: l.color, icon: l.icon, total: l.total, done: l.done }
    }
}

impl From<core::Item> for Item {
    fn from(i: core::Item) -> Self {
        Self { id: i.id, list_id: i.list_id, text: i.text, quantity: i.quantity, note: i.note, checked: i.checked }
    }
}

impl From<core::Repeat> for Repeat {
    fn from(repeat: core::Repeat) -> Self {
        match repeat {
            core::Repeat::Never => Self::Never,
            core::Repeat::Days(every) => Self::Days { every },
            core::Repeat::Weekdays(days) => Self::Weekdays { days },
            core::Repeat::Monthly => Self::Monthly,
        }
    }
}

impl From<Repeat> for core::Repeat {
    fn from(repeat: Repeat) -> Self {
        match repeat {
            Repeat::Never => Self::Never,
            Repeat::Days { every } => Self::Days(every),
            Repeat::Weekdays { days } => Self::Weekdays(days),
            Repeat::Monthly => Self::Monthly,
        }
    }
}

impl From<core::Reminder> for Reminder {
    fn from(r: core::Reminder) -> Self {
        Self { id: r.id, list_id: r.list_id, item_id: r.item_id, starts_at: r.starts_at, repeat: r.repeat.into() }
    }
}

impl From<core::Alert> for Alert {
    fn from(a: core::Alert) -> Self {
        Self {
            reminder_id: a.reminder_id,
            list_id: a.list_id,
            item_id: a.item_id,
            occurrence: a.occurrence,
            at_millis: a.at_millis,
            list_name: a.list_name,
            item_text: a.item_text,
        }
    }
}
