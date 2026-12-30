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

#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum StoreError {
    #[error("élément introuvable")]
    NotFound,
    #[error("le texte est vide")]
    EmptyText,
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
}

impl From<core::Error> for StoreError {
    fn from(error: core::Error) -> Self {
        match error {
            core::Error::NotFound => Self::NotFound,
            core::Error::EmptyText => Self::EmptyText,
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
