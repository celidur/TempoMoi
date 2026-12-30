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
    /// Sonne comme un réveil, même en silencieux, au lieu d'une simple notification.
    pub alarm: bool,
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
    /// Sonne comme un réveil, même en silencieux, au lieu d'une simple notification.
    pub alarm: bool,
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

/// Ce que l'utilisateur a choisi dans les réglages. Tout est désactivé tant que `enabled` est faux.
#[derive(Debug, Clone, uniffi::Record)]
pub struct GameSettings {
    pub enabled: bool,
    pub boss: bool,
    /// Le boss mange des points les jours où il n'est pas battu.
    pub losses: bool,
    pub rewards: bool,
    /// Propose les grosses journées d'étude.
    pub study: bool,
    /// Tâches à faire pour battre le boss, de 1 à 20.
    pub goal: u32,
    pub map: bool,
    /// Prix d'un pas sur la carte, de 50 à 500.
    pub step_cost: u32,
    /// Un gardien barre la sortie de chaque zone.
    pub guardians: bool,
    /// Une tâche de plus par zone pour battre le boss, trois au plus.
    pub stronger: bool,
    /// Un boss battu laisse parfois un butin.
    pub loot: bool,
    pub focus: bool,
    /// Durée d'une séance de concentration, de 5 à 60.
    pub focus_minutes: u32,
    pub companion: bool,
}

/// La partie en cours.
#[derive(Debug, Clone, uniffi::Record)]
pub struct Game {
    pub settings: GameSettings,
    pub points: u32,
    pub done_today: u32,
    pub goal_today: u32,
    /// Le boss change chaque jour de la semaine : de 1 (lundi) à 7 (dimanche).
    pub boss: u8,
    pub defeated: bool,
    /// Points que le boss mangera si la journée s'arrête maintenant.
    pub threat: u32,
    pub study_today: bool,
    /// Une grosse journée d'étude empêche de prendre une récompense avant l'objectif.
    pub rewards_locked: bool,
    /// Points mangés que l'utilisateur n'a pas encore vus.
    pub bite: Option<Bite>,
    /// `None` si la carte est désactivée, comme les trois champs suivants.
    pub map: Option<GameMap>,
    pub loot: Option<LootBag>,
    pub focus: Option<Focus>,
    pub companion: Option<Pet>,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct GameMap {
    /// À partir de 0. Les six premières ont un nom.
    pub zone: u32,
    /// Place dans la zone, de 0 à `steps - 1`.
    pub step: u32,
    pub steps: u32,
    pub step_cost: u32,
    /// Présent sur la dernière case de la zone, même battu.
    pub guardian: Option<Guardian>,
    /// Assez de points, et pas de gardien debout.
    pub can_advance: bool,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct Guardian {
    /// Tâches encore à faire pour le battre, sur autant de jours qu'il faut.
    pub left: u32,
    pub life: u32,
    pub reward: u32,
}

#[derive(Debug, Clone, Copy, uniffi::Enum)]
pub enum Loot {
    /// Des points en plus.
    Treasure,
    /// Évite la prochaine morsure.
    Shield,
    /// Un coup d'avance sur le boss du lendemain.
    Potion,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct LootBag {
    /// Laissé par le boss du jour.
    pub found: Option<Loot>,
    pub treasure: u32,
    pub shields: u32,
    /// La potion d'hier donne un coup d'avance aujourd'hui.
    pub head_start: bool,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct Focus {
    pub minutes: u32,
    pub points: u32,
    /// Fin de la séance en cours.
    pub ends_at: Option<i64>,
    pub done_today: u32,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct Pet {
    /// Vide tant que l'utilisateur ne l'a pas nommé.
    pub name: String,
    /// Une couleur de liste.
    pub color: String,
    /// 0 : œuf, 1 : petit, 2 : grand.
    pub stage: u8,
    /// Tâches encore à faire avant de grandir.
    pub next_stage: Option<u32>,
    pub gear: Vec<Gear>,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct Gear {
    pub id: String,
    pub cost: u32,
    pub owned: bool,
    pub worn: bool,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct Bite {
    pub days: u32,
    pub points: u32,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct Reward {
    pub id: String,
    pub name: String,
    pub cost: u32,
}

/// Apparence de l'app. `System` suit le réglage du téléphone.
#[derive(Debug, Clone, Copy, uniffi::Enum)]
pub enum Theme {
    System,
    Light,
    Dark,
}

/// Ce que l'import a ajouté ou modifié.
#[derive(Debug, Clone, uniffi::Record)]
pub struct ImportSummary {
    pub lists: u32,
    pub items: u32,
    pub reminders: u32,
    /// La partie du fichier a été reprise, car ce téléphone n'en avait pas.
    pub game: bool,
}

#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum StoreError {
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
    #[uniffi::method(default(alarm = false))]
    pub fn set_reminder(
        &self,
        list_id: String,
        item_id: Option<String>,
        starts_at: String,
        repeat: Repeat,
        alarm: bool,
    ) -> Result<Reminder> {
        Ok(self.lock().set_reminder(&list_id, item_id.as_deref(), &starts_at, repeat.into(), alarm)?.into())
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

    // Réglages et sauvegarde

    pub fn theme(&self) -> Result<Theme> {
        Ok(match self.lock().theme()? {
            core::Theme::System => Theme::System,
            core::Theme::Light => Theme::Light,
            core::Theme::Dark => Theme::Dark,
        })
    }

    pub fn set_theme(&self, theme: Theme) -> Result<()> {
        Ok(self.lock().set_theme(match theme {
            Theme::System => core::Theme::System,
            Theme::Light => core::Theme::Light,
            Theme::Dark => core::Theme::Dark,
        })?)
    }

    /// Toutes les données en JSON, sans ce qui a été supprimé.
    pub fn export_backup(&self) -> Result<String> {
        Ok(self.lock().export_backup()?)
    }

    /// Ajoute le contenu d'un fichier exporté, sans rien supprimer. En cas d'erreur, rien n'est modifié.
    pub fn import_backup(&self, text: String) -> Result<ImportSummary> {
        let done = self.lock().import_backup(&text)?;
        Ok(ImportSummary { lists: done.lists, items: done.items, reminders: done.reminders, game: done.game })
    }

    // Mode jeu

    pub fn game_settings(&self) -> Result<GameSettings> {
        Ok(self.lock().game_settings()?.into())
    }

    pub fn set_game_settings(&self, settings: GameSettings, time_zone: String, now_millis: i64) -> Result<()> {
        Ok(self.lock().set_game_settings(settings.into(), &time_zone, now_millis)?)
    }

    /// Termine les jours passés, puis renvoie la partie. Appeler `reset_routines` avant.
    pub fn game(&self, time_zone: String, now_millis: i64) -> Result<Game> {
        Ok(self.lock().game(&time_zone, now_millis)?.into())
    }

    /// L'utilisateur a vu les points perdus.
    pub fn dismiss_bite(&self) -> Result<()> {
        Ok(self.lock().dismiss_bite()?)
    }

    /// Fait d'aujourd'hui une grosse journée d'étude, jusqu'à la remise à zéro. Impossible une fois l'objectif atteint.
    pub fn start_study_day(&self, time_zone: String, now_millis: i64) -> Result<()> {
        Ok(self.lock().start_study_day(&time_zone, now_millis)?)
    }

    /// Si la liste compte en entier dans le jeu. Sinon, une liste simple ne compte que ses éléments avec rappel,
    /// et une routine ne compte pas.
    pub fn list_in_game(&self, list_id: String) -> Result<bool> {
        Ok(self.lock().list_in_game(&list_id)?)
    }

    pub fn set_list_in_game(&self, list_id: String, in_game: bool) -> Result<()> {
        Ok(self.lock().set_list_in_game(&list_id, in_game)?)
    }

    /// De la moins chère à la plus chère.
    pub fn rewards(&self) -> Result<Vec<Reward>> {
        Ok(self.lock().rewards()?.into_iter().map(Into::into).collect())
    }

    pub fn add_reward(&self, name: String, cost: u32) -> Result<Reward> {
        Ok(self.lock().add_reward(&name, cost)?.into())
    }

    pub fn update_reward(&self, id: String, name: String, cost: u32) -> Result<()> {
        Ok(self.lock().update_reward(&id, &name, cost)?)
    }

    pub fn delete_reward(&self, id: String) -> Result<()> {
        Ok(self.lock().delete_reward(&id)?)
    }

    pub fn restore_reward(&self, id: String) -> Result<()> {
        Ok(self.lock().restore_reward(&id)?)
    }

    /// Dépense les points et renvoie l'identifiant de l'achat, pour pouvoir annuler.
    pub fn buy_reward(&self, id: String, time_zone: String, now_millis: i64) -> Result<String> {
        Ok(self.lock().buy_reward(&id, &time_zone, now_millis)?)
    }

    pub fn cancel_purchase(&self, purchase_id: String) -> Result<()> {
        Ok(self.lock().cancel_purchase(&purchase_id)?)
    }

    /// Achète un pas sur la carte.
    pub fn advance(&self, time_zone: String, now_millis: i64) -> Result<()> {
        Ok(self.lock().advance(&time_zone, now_millis)?)
    }

    /// Revient d'un pas et rend les points. Impossible après avoir battu le gardien de la case.
    pub fn undo_advance(&self) -> Result<()> {
        Ok(self.lock().undo_advance()?)
    }

    /// Renvoie la fin de la séance. Les points arrivent alors, au prochain appel de `game`.
    pub fn start_focus(&self, time_zone: String, now_millis: i64) -> Result<i64> {
        Ok(self.lock().start_focus(&time_zone, now_millis)?)
    }

    /// Arrête la séance en cours, sans points.
    pub fn cancel_focus(&self) -> Result<()> {
        Ok(self.lock().cancel_focus()?)
    }

    /// Un nom vide revient au nom par défaut de l'app.
    pub fn set_companion(&self, name: String, color: String) -> Result<()> {
        Ok(self.lock().set_companion(&name, &color)?)
    }

    /// Achète un objet et le met au compagnon.
    pub fn buy_gear(&self, id: String, time_zone: String, now_millis: i64) -> Result<()> {
        Ok(self.lock().buy_gear(&id, &time_zone, now_millis)?)
    }

    /// Annule un achat et rend les points.
    pub fn return_gear(&self, id: String) -> Result<()> {
        Ok(self.lock().return_gear(&id)?)
    }

    /// Met ou retire un objet acheté. Le mettre retire celui de la même place.
    pub fn wear_gear(&self, id: String, worn: bool) -> Result<()> {
        Ok(self.lock().wear_gear(&id, worn)?)
    }
}

impl From<core::Error> for StoreError {
    fn from(error: core::Error) -> Self {
        match error {
            core::Error::NotFound => Self::NotFound,
            core::Error::EmptyText => Self::EmptyText,
            core::Error::InvalidReminder => Self::InvalidReminder,
            core::Error::InvalidGame => Self::InvalidGame,
            core::Error::NotEnoughPoints => Self::NotEnoughPoints,
            core::Error::InvalidBackup => Self::InvalidBackup,
            core::Error::NewerBackup => Self::NewerBackup,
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
        Self {
            id: r.id,
            list_id: r.list_id,
            item_id: r.item_id,
            starts_at: r.starts_at,
            repeat: r.repeat.into(),
            alarm: r.alarm,
        }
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
            alarm: a.alarm,
        }
    }
}

impl From<core::GameSettings> for GameSettings {
    fn from(g: core::GameSettings) -> Self {
        Self {
            enabled: g.enabled,
            boss: g.boss,
            losses: g.losses,
            rewards: g.rewards,
            study: g.study,
            goal: g.goal,
            map: g.map,
            step_cost: g.step_cost,
            guardians: g.guardians,
            stronger: g.stronger,
            loot: g.loot,
            focus: g.focus,
            focus_minutes: g.focus_minutes,
            companion: g.companion,
        }
    }
}

impl From<GameSettings> for core::GameSettings {
    fn from(g: GameSettings) -> Self {
        Self {
            enabled: g.enabled,
            boss: g.boss,
            losses: g.losses,
            rewards: g.rewards,
            study: g.study,
            goal: g.goal,
            map: g.map,
            step_cost: g.step_cost,
            guardians: g.guardians,
            stronger: g.stronger,
            loot: g.loot,
            focus: g.focus,
            focus_minutes: g.focus_minutes,
            companion: g.companion,
        }
    }
}

impl From<core::Game> for Game {
    fn from(g: core::Game) -> Self {
        Self {
            settings: g.settings.into(),
            points: g.points,
            done_today: g.done_today,
            goal_today: g.goal_today,
            boss: g.boss,
            defeated: g.defeated,
            threat: g.threat,
            study_today: g.study_today,
            rewards_locked: g.rewards_locked,
            bite: g.bite.map(Into::into),
            map: g.map.map(Into::into),
            loot: g.loot.map(Into::into),
            focus: g.focus.map(Into::into),
            companion: g.companion.map(Into::into),
        }
    }
}

impl From<core::GameMap> for GameMap {
    fn from(g: core::GameMap) -> Self {
        Self {
            zone: g.zone,
            step: g.step,
            steps: g.steps,
            step_cost: g.step_cost,
            guardian: g.guardian.map(Into::into),
            can_advance: g.can_advance,
        }
    }
}

impl From<core::Guardian> for Guardian {
    fn from(g: core::Guardian) -> Self {
        Self { left: g.left, life: g.life, reward: g.reward }
    }
}

impl From<core::LootBag> for LootBag {
    fn from(g: core::LootBag) -> Self {
        Self { found: g.found.map(Into::into), treasure: g.treasure, shields: g.shields, head_start: g.head_start }
    }
}

impl From<core::Focus> for Focus {
    fn from(g: core::Focus) -> Self {
        Self { minutes: g.minutes, points: g.points, ends_at: g.ends_at, done_today: g.done_today }
    }
}

impl From<core::Pet> for Pet {
    fn from(g: core::Pet) -> Self {
        Self {
            name: g.name,
            color: g.color,
            stage: g.stage,
            next_stage: g.next_stage,
            gear: g.gear.into_iter().map(Into::into).collect(),
        }
    }
}

impl From<core::Gear> for Gear {
    fn from(g: core::Gear) -> Self {
        Self { id: g.id, cost: g.cost, owned: g.owned, worn: g.worn }
    }
}

impl From<core::Loot> for Loot {
    fn from(loot: core::Loot) -> Self {
        match loot {
            core::Loot::Treasure => Self::Treasure,
            core::Loot::Shield => Self::Shield,
            core::Loot::Potion => Self::Potion,
        }
    }
}

impl From<core::Bite> for Bite {
    fn from(g: core::Bite) -> Self {
        Self { days: g.days, points: g.points }
    }
}

impl From<core::Reward> for Reward {
    fn from(g: core::Reward) -> Self {
        Self { id: g.id, name: g.name, cost: g.cost }
    }
}
