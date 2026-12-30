use jiff::{Timestamp, civil::DateTime, tz::TimeZone};
use tempomoi_core::{Error, ListKind, Repeat, Store};

const PARIS: &str = "Europe/Paris";

fn at(local: &str) -> i64 {
    let tz = TimeZone::get(PARIS).unwrap();
    tz.to_timestamp(local.parse::<DateTime>().unwrap()).unwrap().as_millisecond()
}

fn store() -> (Store, String, String) {
    let mut store = Store::open_in_memory().unwrap();
    let list = store.create_list("Matin", ListKind::Routine, "orange", "sun").unwrap().id;
    let item = store.add_item(&list, "Vitamines", None).unwrap().id;
    (store, list, item)
}

fn next(store: &Store, now: &str, limit: u32) -> Vec<String> {
    store.upcoming_alerts(PARIS, at(now), limit).unwrap().into_iter().map(|a| a.occurrence).collect()
}

fn dates(start: &str, repeat: Repeat, now: &str, limit: u32) -> Vec<String> {
    let (mut store, list, _) = store();
    store.set_reminder(&list, None, start, repeat, false).unwrap();
    next(&store, now, limit).into_iter().map(|o| o[..10].to_string()).collect()
}

#[test]
fn single_reminder_rings_once() {
    assert_eq!(dates("2027-01-04T07:00", Repeat::Never, "2027-01-01T00:00", 5), ["2027-01-04"]);
    assert!(dates("2027-01-04T07:00", Repeat::Never, "2027-01-04T07:00", 5).is_empty());
}

#[test]
fn every_n_days_counts_from_the_start() {
    assert_eq!(dates("2027-01-01T07:00", Repeat::Days(3), "2027-01-05T00:00", 2), ["2027-01-07", "2027-01-10"]);
    assert_eq!(dates("2027-01-01T07:00", Repeat::Days(1), "2030-06-01T08:00", 1), ["2030-06-02"]);
}

#[test]
fn weekdays_skip_the_start_when_it_is_not_chosen() {
    // Le 1er janvier 2027 est un vendredi.
    let repeat = Repeat::Weekdays(vec![3, 1, 3]);
    assert_eq!(dates("2027-01-01T07:00", repeat, "2026-12-30T00:00", 3), ["2027-01-04", "2027-01-06", "2027-01-11"]);
    assert_eq!(dates("2027-01-04T07:00", Repeat::Weekdays(vec![1]), "2027-01-04T07:00", 1), ["2027-01-11"]);
}

#[test]
fn monthly_uses_the_last_day_of_short_months() {
    let months = dates("2028-01-31T09:00", Repeat::Monthly, "2028-01-31T10:00", 3);
    assert_eq!(months, ["2028-02-29", "2028-03-31", "2028-04-30"]);
    assert_eq!(dates("2027-01-31T09:00", Repeat::Monthly, "2027-02-28T10:00", 1), ["2027-03-31"]);
}

#[test]
fn local_time_is_kept_across_clock_changes() {
    let (mut store, list, _) = store();
    store.set_reminder(&list, None, "2027-03-27T07:00", Repeat::Days(1), false).unwrap();
    let alerts = store.upcoming_alerts(PARIS, at("2027-03-27T00:00"), 2).unwrap();
    assert_eq!(alerts[1].at_millis - alerts[0].at_millis, 23 * 3_600_000);
    // 2 h 30 n'existe pas ce jour-là : l'alerte sonne à 3 h 30.
    store.set_reminder(&list, None, "2027-03-28T02:30", Repeat::Never, false).unwrap();
    let alert = &store.upcoming_alerts(PARIS, at("2027-03-28T00:00"), 1).unwrap()[0];
    assert_eq!(alert.at_millis, at("2027-03-28T03:30"));
}

#[test]
fn time_follows_the_traveller() {
    let (mut store, list, _) = store();
    store.set_reminder(&list, None, "2027-01-04T07:00", Repeat::Never, false).unwrap();
    let alert = &store.upcoming_alerts("America/Montreal", at("2027-01-01T00:00"), 1).unwrap()[0];
    assert_eq!(Timestamp::from_millisecond(alert.at_millis).unwrap().to_string(), "2027-01-04T12:00:00Z");
}

#[test]
fn done_early_skips_only_that_occurrence() {
    let (mut store, list, _) = store();
    let id = store.set_reminder(&list, None, "2027-01-04T07:00", Repeat::Days(1), false).unwrap().id;
    let first = next(&store, "2027-01-04T06:00", 1).remove(0);
    store.complete_occurrence(&id, &first).unwrap();
    assert_eq!(next(&store, "2027-01-04T06:00", 1), ["2027-01-05T07:00:00"]);
}

#[test]
fn snooze_rings_again_then_done_stops_it() {
    let (mut store, list, item) = store();
    let id = store.set_reminder(&list, Some(&item), "2027-01-04T07:00", Repeat::Never, false).unwrap().id;
    let first = "2027-01-04T07:00:00";
    store.snooze_occurrence(&id, first, at("2027-01-04T07:30")).unwrap();
    let alerts = store.upcoming_alerts(PARIS, at("2027-01-04T07:05"), 5).unwrap();
    assert_eq!(alerts.len(), 1);
    assert_eq!((alerts[0].occurrence.as_str(), alerts[0].at_millis), (first, at("2027-01-04T07:30")));
    store.complete_occurrence(&id, first).unwrap();
    assert!(next(&store, "2027-01-04T07:05", 5).is_empty());
    assert!(store.list(&list).unwrap().items[0].checked);
}

#[test]
fn checked_or_deleted_targets_stay_silent() {
    let mut store = Store::open_in_memory().unwrap();
    let list = store.create_list("Courses", ListKind::Simple, "green", "cart").unwrap().id;
    let item = store.add_item(&list, "Lait", None).unwrap().id;
    store.set_reminder(&list, Some(&item), "2027-01-04T07:00", Repeat::Days(1), false).unwrap();
    let count = |store: &Store| next(store, "2027-01-01T00:00", 3).len();
    assert_eq!(count(&store), 3);
    store.set_checked(&item, true).unwrap();
    assert_eq!(count(&store), 0);
    store.set_checked(&item, false).unwrap();
    store.delete_item(&item).unwrap();
    assert_eq!(count(&store), 0);
    store.restore_item(&item).unwrap();
    store.delete_list(&list).unwrap();
    assert_eq!(count(&store), 0);
    store.restore_list(&list).unwrap();
    assert_eq!(count(&store), 3);
}

#[test]
fn alerts_are_merged_by_date_and_limited() {
    let (mut store, list, item) = store();
    store.set_reminder(&list, None, "2027-01-04T07:00", Repeat::Days(1), false).unwrap();
    store.set_reminder(&list, Some(&item), "2027-01-04T20:00", Repeat::Days(1), false).unwrap();
    let expected = ["2027-01-04T07:00:00", "2027-01-04T20:00:00", "2027-01-05T07:00:00"];
    assert_eq!(next(&store, "2027-01-01T00:00", 3), expected);
}

#[test]
fn a_target_has_one_reminder_that_can_be_replaced_or_removed() {
    let (mut store, list, _) = store();
    store.set_reminder(&list, None, "2027-01-04T07:00", Repeat::Monthly, false).unwrap();
    let id = store.set_reminder(&list, None, "2027-01-05T08:00", Repeat::Weekdays(vec![2, 1]), false).unwrap().id;
    let saved = store.reminder(&list, None).unwrap().unwrap();
    assert_eq!((saved.starts_at.as_str(), saved.repeat), ("2027-01-05T08:00:00", Repeat::Weekdays(vec![1, 2])));
    store.remove_reminder(&id).unwrap();
    assert_eq!(store.reminder(&list, None).unwrap(), None);
}

#[test]
fn invalid_values_are_refused() {
    let (mut store, list, item) = store();
    for (start, repeat) in [
        ("demain", Repeat::Never),
        ("2027-02-30T07:00", Repeat::Never),
        ("2027-01-04T07:00", Repeat::Days(0)),
        ("2027-01-04T07:00", Repeat::Weekdays(vec![])),
        ("2027-01-04T07:00", Repeat::Weekdays(vec![8])),
    ] {
        assert!(matches!(store.set_reminder(&list, None, start, repeat, false), Err(Error::InvalidReminder)));
    }
    let other = store.create_list("Autre", ListKind::Simple, "blue", "list").unwrap().id;
    let wrong_list = store.set_reminder(&other, Some(&item), "2027-01-04T07:00", Repeat::Never, false);
    assert!(matches!(wrong_list, Err(Error::NotFound)));
}

#[test]
fn a_list_shows_the_next_alert_of_each_reminder() {
    let (mut store, list, item) = store();
    let id = store.set_reminder(&list, None, "2027-01-04T07:00", Repeat::Days(1), false).unwrap().id;
    store.set_reminder(&list, Some(&item), "2027-01-04T20:00", Repeat::Days(1), false).unwrap();
    let other = store.create_list("Autre", ListKind::Simple, "blue", "list").unwrap().id;
    store.set_reminder(&other, None, "2027-01-04T06:00", Repeat::Never, false).unwrap();
    store.snooze_occurrence(&id, "2027-01-04T07:00", at("2027-01-04T07:30")).unwrap();

    let alerts = store.next_alerts(&list, PARIS, at("2027-01-04T07:05")).unwrap();
    let times: Vec<_> = alerts.iter().map(|a| a.at_millis).collect();
    assert_eq!(times, [at("2027-01-04T07:30"), at("2027-01-04T20:00")]);
}

#[test]
fn an_alarm_stays_an_alarm_when_snoozed() {
    let (mut store, list, item) = store();
    let quiet = store.set_reminder(&list, None, "2027-01-04T06:00", Repeat::Never, false).unwrap();
    let loud = store.set_reminder(&list, Some(&item), "2027-01-04T07:00", Repeat::Days(1), true).unwrap();
    assert!(!quiet.alarm && loud.alarm);
    assert!(store.reminder(&list, Some(&item)).unwrap().unwrap().alarm);

    let alarms = |store: &Store, now: &str| -> Vec<bool> {
        store.upcoming_alerts(PARIS, at(now), 2).unwrap().into_iter().map(|a| a.alarm).collect()
    };
    assert_eq!(alarms(&store, "2027-01-04T05:00"), [false, true]);
    store.snooze_occurrence(&loud.id, "2027-01-04T07:00:00", at("2027-01-04T07:30")).unwrap();
    assert_eq!(alarms(&store, "2027-01-04T07:01"), [true, true]);

    // Remplacer le rappel change aussi ce choix.
    store.set_reminder(&list, Some(&item), "2027-01-04T07:00", Repeat::Days(1), false).unwrap();
    assert_eq!(alarms(&store, "2027-01-04T05:00"), [false, false]);
}
