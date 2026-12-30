use jiff::{Timestamp, ToSpan, tz::TimeZone};
use tempomoi_core::{Bite, Error, GameSettings, ListKind, Repeat, Store};

const PARIS: &str = "Europe/Paris";

/// Midi, `days` jours après la journée en cours. Les tâches sont cochées à l'heure réelle.
fn noon(days: i64) -> i64 {
    let tz = TimeZone::get(PARIS).unwrap();
    let today = tz.to_datetime(Timestamp::now()).checked_sub(4.hours()).unwrap().date();
    tz.to_timestamp(today.checked_add(days.days()).unwrap().at(12, 0, 0, 0)).unwrap().as_millisecond()
}

fn change(store: &mut Store, day: i64, edit: impl FnOnce(&mut GameSettings)) {
    let mut settings = store.game_settings().unwrap();
    edit(&mut settings);
    store.set_game_settings(settings, PARIS, noon(day)).unwrap();
}

/// Une routine de cinq éléments, avec le jeu activé `day` jours après aujourd'hui.
fn playing(day: i64) -> (Store, String, Vec<String>) {
    let mut store = Store::open_in_memory().unwrap();
    let list = store.create_list("Matin", ListKind::Routine, "orange", "sun").unwrap().id;
    let items = (0..5).map(|i| store.add_item(&list, &format!("Tâche {i}"), None).unwrap().id).collect();
    change(&mut store, day, |s| s.enabled = true);
    (store, list, items)
}

fn check(store: &mut Store, items: &[String]) {
    for item in items {
        store.set_checked(item, true).unwrap();
    }
}

fn points(store: &mut Store, day: i64) -> u32 {
    store.game(PARIS, noon(day)).unwrap().points
}

#[test]
fn the_game_is_off_by_default_and_records_nothing() {
    let mut store = Store::open_in_memory().unwrap();
    let list = store.create_list("Matin", ListKind::Routine, "orange", "sun").unwrap().id;
    let item = store.add_item(&list, "Lit", None).unwrap().id;
    store.set_checked(&item, true).unwrap();
    let game = store.game(PARIS, noon(0)).unwrap();
    assert!(!game.settings.enabled);
    assert_eq!((game.points, game.done_today, game.threat), (0, 0, 0));
    assert!(store.rewards().unwrap().is_empty());
}

#[test]
fn tasks_hit_the_boss_and_unchecking_takes_everything_back() {
    let (mut store, _, items) = playing(0);
    check(&mut store, &items[..2]);
    let game = store.game(PARIS, noon(0)).unwrap();
    assert_eq!((game.points, game.done_today, game.goal_today, game.defeated), (20, 2, 3, false));
    assert_eq!(game.threat, 15);

    check(&mut store, &items[..3]);
    let game = store.game(PARIS, noon(0)).unwrap();
    assert_eq!((game.points, game.defeated, game.threat), (70, true, 0));

    store.set_checked(&items[0], false).unwrap();
    let game = store.game(PARIS, noon(0)).unwrap();
    assert_eq!((game.points, game.defeated), (20, false));
}

#[test]
fn a_routine_reset_keeps_the_points() {
    let (mut store, list, items) = playing(0);
    check(&mut store, &items[..3]);
    assert!(store.reset_routines(PARIS, noon(1)).unwrap());
    assert_eq!(store.list(&list).unwrap().list.done, 0);
    let game = store.game(PARIS, noon(1)).unwrap();
    assert_eq!((game.points, game.done_today, game.bite), (70, 0, None));
}

#[test]
fn a_boss_left_standing_eats_points_once() {
    let (mut store, _, items) = playing(-1);
    check(&mut store, &items[..2]);
    let game = store.game(PARIS, noon(1)).unwrap();
    assert_eq!((game.points, game.bite), (5, Some(Bite { days: 1, points: 15 })));
    assert_eq!(points(&mut store, 1), 5);
    store.dismiss_bite().unwrap();
    assert_eq!(store.game(PARIS, noon(1)).unwrap().bite, None);
}

#[test]
fn a_long_absence_costs_three_days_at_most() {
    let (mut store, _, items) = playing(-1);
    change(&mut store, 0, |s| s.goal = 1);
    check(&mut store, &items);
    assert_eq!(points(&mut store, 0), 90);
    let game = store.game(PARIS, noon(30)).unwrap();
    assert_eq!((game.points, game.bite), (45, Some(Bite { days: 3, points: 45 })));
}

#[test]
fn days_without_the_game_and_the_first_day_cost_nothing() {
    let (mut store, _, items) = playing(0);
    check(&mut store, &items[..3]);
    change(&mut store, 0, |s| s.enabled = false);
    assert_eq!(points(&mut store, 9), 70);
    change(&mut store, 10, |s| s.enabled = true);
    assert_eq!(points(&mut store, 11), 70);
    assert_eq!(points(&mut store, 12), 25);
}

#[test]
fn losses_and_boss_can_be_turned_off() {
    let (mut store, _, items) = playing(-1);
    change(&mut store, 0, |s| s.losses = false);
    check(&mut store, &items[..2]);
    assert_eq!(points(&mut store, 5), 20);

    let (mut store, _, items) = playing(-1);
    change(&mut store, 0, |s| s.boss = false);
    check(&mut store, &items[..4]);
    assert_eq!(points(&mut store, 0), 40);
    assert_eq!(points(&mut store, 5), 40);
}

#[test]
fn raising_the_goal_after_a_win_keeps_it() {
    let (mut store, _, items) = playing(0);
    check(&mut store, &items[..3]);
    change(&mut store, 0, |s| s.goal = 5);
    let game = store.game(PARIS, noon(0)).unwrap();
    assert_eq!((game.points, game.defeated, game.threat), (70, true, 0));
    let settings = GameSettings { goal: 0, ..game.settings };
    assert!(matches!(store.set_game_settings(settings, PARIS, noon(0)), Err(Error::InvalidGame)));
}

#[test]
fn a_study_day_asks_for_more_and_locks_rewards() {
    let (mut store, _, items) = playing(0);
    let reward = store.rewards().unwrap()[0].clone();
    check(&mut store, &items[..2]);
    store.start_study_day(PARIS, noon(0)).unwrap();
    check(&mut store, &items[..4]);
    let game = store.game(PARIS, noon(0)).unwrap();
    assert_eq!((game.points, game.goal_today, game.rewards_locked), (40, 5, true));
    assert!(matches!(store.buy_reward(&reward.id, PARIS, noon(0)), Err(Error::InvalidGame)));

    check(&mut store, &items);
    let game = store.game(PARIS, noon(0)).unwrap();
    assert_eq!((game.points, game.rewards_locked), (130, false));
    store.buy_reward(&reward.id, PARIS, noon(0)).unwrap();
    assert!(!store.game(PARIS, noon(1)).unwrap().study_today);

    let (mut store, _, items) = playing(0);
    check(&mut store, &items[..3]);
    assert!(matches!(store.start_study_day(PARIS, noon(0)), Err(Error::InvalidGame)));
}

#[test]
fn rewards_cost_points_and_a_purchase_can_be_cancelled() {
    let (mut store, _, items) = playing(0);
    assert_eq!(store.rewards().unwrap().len(), 3);
    let reward = store.add_reward(" Glace ", 25).unwrap();
    assert_eq!(store.rewards().unwrap()[0].name, "Glace");
    check(&mut store, &items[..2]);
    assert!(matches!(store.buy_reward(&reward.id, PARIS, noon(0)), Err(Error::NotEnoughPoints)));
    check(&mut store, &items[..3]);
    let purchase = store.buy_reward(&reward.id, PARIS, noon(0)).unwrap();
    assert_eq!(points(&mut store, 0), 45);
    store.cancel_purchase(&purchase).unwrap();
    assert_eq!(points(&mut store, 0), 70);

    store.update_reward(&reward.id, "Glace", 200).unwrap();
    assert_eq!(store.rewards().unwrap().last().unwrap().cost, 200);
    assert!(matches!(store.add_reward("Rien", 0), Err(Error::InvalidGame)));
    for reward in store.rewards().unwrap() {
        store.delete_reward(&reward.id).unwrap();
    }
    change(&mut store, 0, |s| s.enabled = false);
    change(&mut store, 0, |s| s.enabled = true);
    assert!(store.rewards().unwrap().is_empty());
    store.restore_reward(&reward.id).unwrap();
}

#[test]
fn a_simple_list_counts_only_items_with_a_reminder_unless_chosen() {
    let (mut store, routine, items) = playing(0);
    let list = store.create_list("Courses", ListKind::Simple, "green", "cart").unwrap().id;
    let milk = store.add_item(&list, "Lait", None).unwrap().id;
    let bill = store.add_item(&list, "Facture", None).unwrap().id;
    store.set_reminder(&list, Some(&bill), "2020-01-01T08:00", Repeat::Never, false).unwrap();
    assert!(!store.list_in_game(&list).unwrap() && store.list_in_game(&routine).unwrap());
    check(&mut store, &[milk.clone(), bill]);
    assert_eq!(points(&mut store, 0), 10);

    store.set_checked(&milk, false).unwrap();
    store.set_list_in_game(&list, true).unwrap();
    store.set_checked(&milk, true).unwrap();
    assert_eq!(points(&mut store, 0), 20);

    store.set_list_in_game(&routine, false).unwrap();
    check(&mut store, &items);
    assert_eq!(points(&mut store, 0), 20);
}

#[test]
fn done_counts_once_from_a_notification() {
    let (mut store, routine, items) = playing(0);
    let list = store.create_list("Maison", ListKind::Simple, "blue", "home").unwrap().id;
    let plants = store.add_item(&list, "Plantes", None).unwrap().id;
    let daily = store.set_reminder(&list, Some(&plants), "2020-01-01T08:00", Repeat::Days(1), false).unwrap().id;
    for occurrence in ["2020-01-01T08:00", "2020-01-01T08:00", "2020-01-02T08:00"] {
        store.complete_occurrence(&daily, occurrence).unwrap();
    }
    assert_eq!(points(&mut store, 0), 20);

    // Dans une routine, la case cochée compte, pas le rappel de la routine.
    let item = store.set_reminder(&routine, Some(&items[0]), "2020-01-01T08:00", Repeat::Days(1), false).unwrap().id;
    store.complete_occurrence(&item, "2020-01-01T08:00").unwrap();
    store.complete_occurrence(&item, "2020-01-01T08:00").unwrap();
    let whole = store.set_reminder(&routine, None, "2020-01-01T08:00", Repeat::Days(1), false).unwrap().id;
    store.complete_occurrence(&whole, "2020-01-01T08:00").unwrap();
    assert_eq!(points(&mut store, 0), 70);
    store.set_checked(&items[0], false).unwrap();
    assert_eq!(points(&mut store, 0), 20);
}
