use jiff::{Timestamp, ToSpan, civil::DateTime, tz::TimeZone};
use tempomoi_core::{Alert, ListKind, Repeat, Store};

const PARIS: &str = "Europe/Paris";

/// Les cases sont cochées à l'heure réelle : les tests partent donc d'aujourd'hui.
struct Clock(DateTime);

impl Clock {
    fn new() -> Self {
        let now = TimeZone::get(PARIS).unwrap().to_datetime(Timestamp::now());
        let day = now.checked_sub(4.hours()).unwrap().date();
        Self(day.at(0, 0, 0, 0))
    }

    fn local(&self, days: i64, hour: i64) -> DateTime {
        self.0.checked_add(days.days().hours(hour)).unwrap()
    }

    fn at(&self, days: i64, hour: i64) -> i64 {
        TimeZone::get(PARIS).unwrap().to_timestamp(self.local(days, hour)).unwrap().as_millisecond()
    }

    fn text(&self, days: i64, hour: i64) -> String {
        self.local(days, hour).to_string()
    }
}

fn routine() -> (Store, String, String) {
    let mut store = Store::open_in_memory().unwrap();
    let list = store.create_list("Matin", ListKind::Routine, "orange", "sun").unwrap().id;
    let item = store.add_item(&list, "Vitamines", None).unwrap().id;
    (store, list, item)
}

fn checked(store: &Store, list: &str) -> bool {
    store.list(list).unwrap().items[0].checked
}

fn occurrences(alerts: &[Alert]) -> Vec<&str> {
    alerts.iter().map(|a| a.occurrence.as_str()).collect()
}

#[test]
fn a_template_can_be_copied_and_stays_intact() {
    let mut store = Store::open_in_memory().unwrap();
    let template = store.create_list("Valise", ListKind::Template, "blue", "suitcase").unwrap().id;
    let first = store.add_item(&template, "Passeport", None).unwrap().id;
    let second = store.add_item(&template, "T-shirts", Some("5")).unwrap().id;
    store.update_item(&second, "T-shirts", Some("5"), Some("coton")).unwrap();
    store.set_checked(&first, true).unwrap();

    let copy = store.copy_list(&template, "Rome").unwrap();
    assert_eq!((copy.kind, copy.color.as_str(), copy.total, copy.done), (ListKind::Simple, "blue", 2, 0));
    let items = store.list(&copy.id).unwrap().items;
    assert_eq!(items[0].text, "Passeport");
    assert_eq!((items[1].quantity.as_deref(), items[1].note.as_deref()), (Some("5"), Some("coton")));
    store.delete_item(&items[0].id).unwrap();
    assert_eq!(store.list(&template).unwrap().items.len(), 2);
}

#[test]
fn a_routine_without_reminder_resets_each_day_at_the_chosen_hour() {
    let (mut store, list, item) = routine();
    let clock = Clock::new();
    store.set_checked(&item, true).unwrap();
    assert!(!store.reset_routines(PARIS, clock.at(1, 3)).unwrap());
    assert!(checked(&store, &list));
    assert!(store.reset_routines(PARIS, clock.at(1, 5)).unwrap());
    assert!(!checked(&store, &list));

    store.set_checked(&item, true).unwrap();
    store.set_day_start(6 * 60).unwrap();
    assert!(!store.reset_routines(PARIS, clock.at(1, 5)).unwrap());
    assert!(store.set_day_start(24 * 60).is_err());
}

#[test]
fn a_routine_follows_the_days_of_its_reminder() {
    let (mut store, list, item) = routine();
    let clock = Clock::new();
    store.set_reminder(&list, None, &clock.text(0, 20), Repeat::Days(3), false).unwrap();
    store.set_checked(&item, true).unwrap();
    assert!(!store.reset_routines(PARIS, clock.at(2, 12)).unwrap());
    assert!(store.today(PARIS, clock.at(2, 12)).unwrap().routines.is_empty());
    // Remise à zéro dès le matin, avant le rappel du soir.
    assert!(store.reset_routines(PARIS, clock.at(3, 5)).unwrap());
    assert_eq!(store.today(PARIS, clock.at(3, 5)).unwrap().routines.len(), 1);
}

#[test]
fn simple_lists_and_templates_are_never_reset() {
    let mut store = Store::open_in_memory().unwrap();
    for kind in [ListKind::Simple, ListKind::Template] {
        let list = store.create_list("Liste", kind, "blue", "list").unwrap().id;
        let item = store.add_item(&list, "A", None).unwrap().id;
        store.set_checked(&item, true).unwrap();
    }
    assert!(!store.reset_routines(PARIS, Clock::new().at(30, 12)).unwrap());
}

#[test]
fn finishing_early_skips_today_but_not_tomorrow() {
    let (mut store, list, item) = routine();
    let clock = Clock::new();
    store.set_reminder(&list, None, &clock.text(0, 20), Repeat::Days(1), false).unwrap();
    store.set_reminder(&list, Some(&item), &clock.text(0, 21), Repeat::Days(1), false).unwrap();
    let next = |store: &Store| {
        let alerts = store.upcoming_alerts(PARIS, clock.at(0, 5), 2).unwrap();
        alerts.into_iter().map(|a| a.occurrence).collect::<Vec<_>>()
    };
    assert_eq!(next(&store), [clock.text(0, 20), clock.text(0, 21)]);
    store.set_checked(&item, true).unwrap();
    assert_eq!(next(&store), [clock.text(1, 20), clock.text(1, 21)]);
}

#[test]
fn done_checks_a_routine_item() {
    let (mut store, list, item) = routine();
    let clock = Clock::new();
    let id = store.set_reminder(&list, Some(&item), &clock.text(0, 8), Repeat::Days(1), false).unwrap().id;
    store.complete_occurrence(&id, &clock.text(0, 8)).unwrap();
    assert!(checked(&store, &list));
}

#[test]
fn today_shows_late_and_upcoming_reminders() {
    let mut store = Store::open_in_memory().unwrap();
    let clock = Clock::new();
    let list = store.create_list("Maison", ListKind::Simple, "blue", "home").unwrap().id;
    let mut remind = |text: &str, days, hour, repeat| {
        let item = store.add_item(&list, text, None).unwrap().id;
        store.set_reminder(&list, Some(&item), &clock.text(days, hour), repeat, false).unwrap().id
    };
    let late = remind("Plantes", 2, 9, Repeat::Never);
    remind("Poubelles", 2, 8, Repeat::Days(1));
    remind("Appeler", 3, 18, Repeat::Never);
    remind("Nuit", 4, 2, Repeat::Never);
    remind("Demain", 4, 9, Repeat::Never);

    let today = store.today(PARIS, clock.at(3, 12)).unwrap();
    // Une seule ligne par rappel répété, avec son échéance la plus récente.
    assert_eq!(occurrences(&today.late), [clock.text(2, 9), clock.text(3, 8)]);
    assert_eq!(occurrences(&today.upcoming), [clock.text(3, 18), clock.text(4, 2)]);

    store.snooze_occurrence(&late, &clock.text(2, 9), clock.at(3, 13)).unwrap();
    assert_eq!(store.today(PARIS, clock.at(3, 12)).unwrap().late.len(), 1);
    assert_eq!(store.today(PARIS, clock.at(3, 12)).unwrap().upcoming.len(), 3);
    assert_eq!(store.today(PARIS, clock.at(3, 14)).unwrap().late.len(), 2);
    store.complete_occurrence(&late, &clock.text(2, 9)).unwrap();
    assert_eq!(store.today(PARIS, clock.at(3, 14)).unwrap().late.len(), 1);
}

#[test]
fn a_new_repeating_reminder_is_not_late_from_the_start() {
    let (mut store, list, _) = routine();
    let clock = Clock::new();
    store.set_reminder(&list, None, &clock.text(-10, 0), Repeat::Days(30), false).unwrap();
    let now = Timestamp::now().as_millisecond();
    assert!(store.today(PARIS, now).unwrap().late.is_empty());
}

#[test]
fn what_was_done_early_is_not_late_after_the_reset() {
    let clock = Clock::new();
    // 3 h du matin appartient encore à la journée commencée la veille à 4 h.
    for on_item in [true, false] {
        let (mut store, list, item) = routine();
        let target = on_item.then_some(item.as_str());
        store.set_reminder(&list, target, &clock.text(1, 3), Repeat::Days(1), false).unwrap();
        store.set_checked(&item, true).unwrap();
        assert!(store.reset_routines(PARIS, clock.at(1, 5)).unwrap());
        assert!(store.today(PARIS, clock.at(1, 5)).unwrap().late.is_empty());
        // Le lendemain, rien n'a été coché : l'échéance suivante est bien en retard.
        assert_eq!(occurrences(&store.today(PARIS, clock.at(2, 5)).unwrap().late), [clock.text(2, 3)]);
    }
}

#[test]
fn days_missed_after_a_finished_one_are_still_late() {
    let (mut store, list, item) = routine();
    let clock = Clock::new();
    store.set_reminder(&list, Some(&item), &clock.text(1, 3), Repeat::Days(1), false).unwrap();
    store.set_checked(&item, true).unwrap();
    assert!(store.reset_routines(PARIS, clock.at(3, 5)).unwrap());
    assert_eq!(occurrences(&store.today(PARIS, clock.at(3, 5)).unwrap().late), [clock.text(3, 3)]);
}

#[test]
fn a_partly_finished_routine_is_still_late() {
    let (mut store, list, item) = routine();
    let clock = Clock::new();
    store.add_item(&list, "Étirements", None).unwrap();
    store.set_reminder(&list, None, &clock.text(1, 3), Repeat::Days(1), false).unwrap();
    store.set_checked(&item, true).unwrap();
    assert!(store.reset_routines(PARIS, clock.at(1, 5)).unwrap());
    assert_eq!(occurrences(&store.today(PARIS, clock.at(1, 5)).unwrap().late), [clock.text(1, 3)]);
}
