//! Logique partagée de l'app : listes, éléments et stockage local.

mod model;
mod schema;
mod store;

pub use model::{Item, ListDetail, ListKind, ListSummary};
pub use store::{Error, Result, Store};
