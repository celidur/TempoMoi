use std::{thread::sleep, time::Duration};

use tempomoi_core::{Error, GameSettings, ImportSummary, ListKind, Repeat, Store, Theme};

const PARIS: &str = "Europe/Paris";

fn millis() -> i64 {
    jiff::Timestamp::now().as_millisecond()
}

/// Les modifications se départagent à la milliseconde.
fn later() {
    sleep(Duration::from_millis(3));
}

fn empty() -> Store {
    Store::open_in_memory().unwrap()
}

/// Une liste, un élément coché avec quantité, un autre avec une alarme.
fn filled() -> (Store, String, [String; 2]) {
    let mut store = empty();
    let list = store.create_list("Courses", ListKind::Simple, "green", "cart").unwrap().id;
    let bread = store.add_item(&list, "Pain", Some("2")).unwrap().id;
    let milk = store.add_item(&list, "Lait « entier »", None).unwrap().id;
    store.update_item(&milk, "Lait « entier »", None, Some("1 L\nbio")).unwrap();
    store.set_checked(&bread, true).unwrap();
    store.set_reminder(&list, Some(&milk), "2030-01-04T07:00", Repeat::Weekdays(vec![1, 3]), true).unwrap();
    store.set_reminder(&list, None, "2030-01-05T08:00", Repeat::Monthly, false).unwrap();
    (store, list, [bread, milk])
}

fn play(store: &mut Store) {
    let settings = GameSettings { enabled: true, goal: 5, focus_minutes: 40, ..Default::default() };
    store.set_game_settings(settings, PARIS, millis()).unwrap();
}

#[test]
fn a_new_phone_gets_everything_back() {
    let (mut store, list, [_, milk]) = filled();
    store.set_day_start(5 * 60).unwrap();
    store.set_theme(Theme::Dark).unwrap();
    play(&mut store);
    let routine = store.create_list("Matin", ListKind::Routine, "orange", "sun").unwrap().id;
    let task = store.add_item(&routine, "Vitamines", None).unwrap().id;
    store.set_checked(&task, true).unwrap();
    store.set_list_in_game(&list, true).unwrap();
    store.add_reward("Glace", 25).unwrap();

    let mut other = empty();
    // Le jeu activé sans partie commencée ne gêne pas la reprise.
    play(&mut other);
    let done = other.import_backup(&store.export_backup().unwrap()).unwrap();
    assert_eq!(done, ImportSummary { lists: 2, items: 3, reminders: 2, game: true });

    assert_eq!(other.lists().unwrap(), store.lists().unwrap());
    assert_eq!(other.list(&list).unwrap(), store.list(&list).unwrap());
    assert_eq!(other.reminder(&list, Some(&milk)).unwrap(), store.reminder(&list, Some(&milk)).unwrap());
    assert_eq!(other.day_start().unwrap(), 300);
    assert_eq!(other.theme().unwrap(), Theme::Dark);
    assert!(other.list_in_game(&list).unwrap());
    assert_eq!(other.rewards().unwrap(), store.rewards().unwrap());
    let now = millis();
    assert_eq!(other.game(PARIS, now).unwrap(), store.game(PARIS, now).unwrap());
    assert_eq!(other.game(PARIS, now).unwrap().points, 10);
}

#[test]
fn importing_twice_changes_nothing() {
    let (mut store, ..) = filled();
    let file = store.export_backup().unwrap();
    assert_eq!(store.import_backup(&file).unwrap(), ImportSummary::default());
}

#[test]
fn a_deleted_list_comes_back_as_it_was() {
    let (mut store, list, [bread, _]) = filled();
    let before = store.list(&list).unwrap();
    let file = store.export_backup().unwrap();
    later();
    store.delete_item(&bread).unwrap();
    store.delete_list(&list).unwrap();
    store.import_backup(&file).unwrap();
    assert_eq!(store.list(&list).unwrap(), before);
}

#[test]
fn newer_changes_on_the_phone_are_kept() {
    let (mut store, list, [bread, milk]) = filled();
    let old = store.export_backup().unwrap();
    later();
    store.delete_item(&bread).unwrap();
    store.update_item(&milk, "Lait d'avoine", None, None).unwrap();
    store.set_reminder(&list, Some(&milk), "2031-01-01T09:00", Repeat::Never, false).unwrap();
    let whole = store.reminder(&list, None).unwrap().unwrap().id;
    store.remove_reminder(&whole).unwrap();
    store.set_theme(Theme::Light).unwrap();

    assert_eq!(store.import_backup(&old).unwrap(), ImportSummary::default());
    let items = store.list(&list).unwrap().items;
    assert_eq!(items.iter().map(|i| i.text.as_str()).collect::<Vec<_>>(), ["Lait d'avoine"]);
    assert_eq!(store.reminder(&list, Some(&milk)).unwrap().unwrap().repeat, Repeat::Never);
    assert!(store.reminder(&list, None).unwrap().is_none());
    assert_eq!(store.theme().unwrap(), Theme::Light);
}

#[test]
fn newer_changes_in_the_file_win() {
    let (mut store, list, [_, milk]) = filled();
    let mut other = empty();
    other.import_backup(&store.export_backup().unwrap()).unwrap();
    later();
    store.update_item(&milk, "Lait d'avoine", None, None).unwrap();
    store.set_reminder(&list, Some(&milk), "2031-01-01T09:00", Repeat::Never, false).unwrap();
    let done = other.import_backup(&store.export_backup().unwrap()).unwrap();
    assert_eq!(done, ImportSummary { items: 1, reminders: 1, ..Default::default() });
    assert_eq!(other.list(&list).unwrap(), store.list(&list).unwrap());
    assert_eq!(other.reminder(&list, Some(&milk)).unwrap(), store.reminder(&list, Some(&milk)).unwrap());
}

#[test]
fn a_started_game_is_never_mixed_with_another() {
    let mut phones = [empty(), empty()];
    for (index, store) in phones.iter_mut().enumerate() {
        play(store);
        let list = store.create_list("Matin", ListKind::Routine, "orange", "sun").unwrap().id;
        for _ in 0..=index {
            let item = store.add_item(&list, "Vitamines", None).unwrap().id;
            store.set_checked(&item, true).unwrap();
        }
    }
    let [mut store, other] = phones;
    let done = store.import_backup(&other.export_backup().unwrap()).unwrap();
    assert_eq!((done.lists, done.game), (1, false));
    assert_eq!(store.game(PARIS, millis()).unwrap().points, 10);
}

#[test]
fn a_bad_file_changes_nothing() {
    let (store, list, [_, milk]) = filled();
    let good = store.export_backup().unwrap();
    let mut other = empty();
    for bad in ["", "[]", "{\"app\":\"autre\",\"version\":1}", "{\"app\":\"tempomoi\",\"version\":1}"] {
        assert!(matches!(other.import_backup(bad), Err(Error::InvalidBackup)), "{bad}");
    }
    for (from, to) in [
        ("\"simple\"", "\"carré\""),
        ("weekdays:1,3", "weekdays:9"),
        ("2030-01-04T07:00:00", "demain"),
        ("\"Pain\"", "\"  \""),
        (&format!("\"item_id\": \"{milk}\""), &format!("\"item_id\": \"{list}\"")),
        ("\"day_start\": null", "\"day_start\": 5000"),
        ("\"theme\": null", "\"theme\": \"rose\""),
    ] {
        assert!(good.contains(from), "{from}");
        let bad = good.replace(from, to);
        assert!(matches!(other.import_backup(&bad), Err(Error::InvalidBackup)), "{to}");
    }
    let newer = good.replace("\"version\": 2", "\"version\": 3");
    assert!(matches!(other.import_backup(&newer), Err(Error::NewerBackup)));
    assert!(other.lists().unwrap().is_empty());
    assert_eq!(other.import_backup(&format!("\u{feff}{good}")).unwrap().lists, 1);
}

/// Un fichier d'avant la carte : les réglages qui n'existaient pas prennent leur valeur par défaut.
#[test]
fn the_first_format_is_still_read() {
    let (mut store, _, _) = filled();
    let chosen = GameSettings { enabled: true, goal: 5, ..Default::default() };
    store.set_game_settings(GameSettings { map: false, ..chosen }, PARIS, millis()).unwrap();
    let mut file: serde_json::Value = serde_json::from_str(&store.export_backup().unwrap()).unwrap();
    file["version"] = 1.into();
    let game = file["game"].as_object_mut().unwrap();
    let old = ["enabled", "boss", "losses", "rewards", "study", "goal", "dates", "points", "prizes"];
    game.retain(|key, _| old.contains(&key.as_str()));
    let mut other = empty();
    assert!(other.import_backup(&file.to_string()).unwrap().game);
    assert_eq!(other.game_settings().unwrap(), chosen);
}

/// `cargo test --release -p tempomoi-core --test backup -- --ignored --nocapture`
#[test]
#[ignore = "mesure de vitesse"]
fn speed_with_many_items() {
    let path = std::env::temp_dir().join(format!("tempomoi-{}.db", millis()));
    let mut store = Store::open(&path).unwrap();
    let time = |name: &str, action: &mut dyn FnMut()| {
        let start = std::time::Instant::now();
        action();
        println!("{name} : {:.2} ms", start.elapsed().as_secs_f64() * 1000.0);
    };
    let mut ids = Vec::new();
    time("remplir 100 listes de 100 éléments", &mut || {
        for l in 0..100 {
            let kind = if l % 5 == 0 { ListKind::Routine } else { ListKind::Simple };
            let list = store.create_list(&format!("Liste {l}"), kind, "green", "cart").unwrap().id;
            for i in 0..100 {
                let item = store.add_item(&list, &format!("Élément {i}"), None).unwrap().id;
                if i % 20 == 0 {
                    store.set_reminder(&list, Some(&item), "2026-01-01T07:00", Repeat::Days(1), false).unwrap();
                }
                ids.push(item);
            }
        }
    });
    let list = store.lists().unwrap()[0].id.clone();
    drop(store);
    let mut store = None;
    time("ouvrir la base", &mut || store = Some(Store::open(&path).unwrap()));
    let mut store = store.unwrap();
    time("lire les listes", &mut || {
        let _ = store.lists().unwrap();
    });
    time("lire une liste", &mut || {
        let _ = store.list(&list).unwrap();
    });
    time("cocher un élément", &mut || store.set_checked(&ids[5], true).unwrap());
    time("remettre à zéro", &mut || {
        let _ = store.reset_routines(PARIS, millis()).unwrap();
    });
    time("aujourd'hui", &mut || {
        let _ = store.today(PARIS, millis()).unwrap();
    });
    time("60 prochaines alertes, 500 rappels", &mut || {
        let _ = store.upcoming_alerts(PARIS, millis(), 60).unwrap();
    });
    let mut file = String::new();
    time("exporter", &mut || file = store.export_backup().unwrap());
    println!("fichier : {} Ko", file.len() / 1024);
    time("importer", &mut || {
        let _ = empty().import_backup(&file).unwrap();
    });
    std::fs::remove_file(path).unwrap();
}
