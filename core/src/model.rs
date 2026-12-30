#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ListKind {
    Simple,
    Template,
    Routine,
}

impl ListKind {
    pub(crate) fn as_str(self) -> &'static str {
        match self {
            Self::Simple => "simple",
            Self::Template => "template",
            Self::Routine => "routine",
        }
    }

    pub(crate) fn parse(value: &str) -> Option<Self> {
        match value {
            "simple" => Some(Self::Simple),
            "template" => Some(Self::Template),
            "routine" => Some(Self::Routine),
            _ => None,
        }
    }
}

/// Apparence de l'app. `System` suit le réglage du téléphone.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Theme {
    System,
    Light,
    Dark,
}

impl Theme {
    pub(crate) fn as_str(self) -> &'static str {
        match self {
            Self::System => "system",
            Self::Light => "light",
            Self::Dark => "dark",
        }
    }

    pub(crate) fn parse(value: &str) -> Option<Self> {
        match value {
            "system" => Some(Self::System),
            "light" => Some(Self::Light),
            "dark" => Some(Self::Dark),
            _ => None,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ListSummary {
    pub id: String,
    pub name: String,
    pub kind: ListKind,
    pub color: String,
    pub icon: String,
    pub total: u32,
    pub done: u32,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Item {
    pub id: String,
    pub list_id: String,
    pub text: String,
    pub quantity: Option<String>,
    pub note: Option<String>,
    pub checked: bool,
}

/// Une liste et ses éléments : d'abord ceux à faire, dans l'ordre choisi,
/// puis ceux qui sont cochés, du plus récent au plus ancien.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ListDetail {
    pub list: ListSummary,
    pub items: Vec<Item>,
}
