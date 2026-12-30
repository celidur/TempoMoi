use tempomoi_core::{Error, ListKind, Store};

fn courses() -> (Store, String) {
    let mut store = Store::open_in_memory().unwrap();
    let id = store.create_list(" Courses ", ListKind::Simple, "green", "cart").unwrap().id;
    (store, id)
}

fn texts(store: &Store, list: &str) -> Vec<String> {
    store.list(list).unwrap().items.into_iter().map(|i| i.text).collect()
}

#[test]
fn data_survives_reopening() {
    let path = std::env::temp_dir().join(format!("tempomoi-{}.db", std::process::id()));
    let id = {
        let mut store = Store::open(&path).unwrap();
        let id = store.create_list("Valise", ListKind::Template, "blue", "suitcase").unwrap().id;
        store.add_item(&id, "Passeport", None).unwrap();
        id
    };
    let detail = Store::open(&path).unwrap().list(&id).unwrap();
    assert_eq!(detail.list.kind, ListKind::Template);
    assert_eq!(detail.items[0].text, "Passeport");
    for suffix in ["", "-wal", "-shm"] {
        let _ = std::fs::remove_file(format!("{}{suffix}", path.display()));
    }
}

#[test]
fn text_is_trimmed_and_required() {
    let (mut store, id) = courses();
    assert_eq!(store.lists().unwrap()[0].name, "Courses");
    assert!(matches!(store.add_item(&id, "  ", None), Err(Error::EmptyText)));
    assert_eq!(store.add_item(&id, " Lait ", Some(" ")).unwrap().quantity, None);
}

#[test]
fn checked_items_go_last_and_are_counted() {
    let (mut store, id) = courses();
    let lait = store.add_item(&id, "Lait", Some("2 L")).unwrap().id;
    store.add_item(&id, "Pain", None).unwrap();
    store.set_checked(&lait, true).unwrap();
    assert_eq!(texts(&store, &id), ["Pain", "Lait"]);
    let list = store.list(&id).unwrap().list;
    assert_eq!((list.total, list.done), (2, 1));
    store.set_checked(&lait, false).unwrap();
    assert_eq!(texts(&store, &id), ["Lait", "Pain"]);
}

#[test]
fn items_move_and_index_is_clamped() {
    let (mut store, id) = courses();
    let ids: Vec<_> = ["A", "B", "C"].map(|t| store.add_item(&id, t, None).unwrap().id).into();
    store.move_item(&ids[2], 0).unwrap();
    assert_eq!(texts(&store, &id), ["C", "A", "B"]);
    store.move_item(&ids[2], 99).unwrap();
    assert_eq!(texts(&store, &id), ["A", "B", "C"]);
}

#[test]
fn deletions_can_be_undone() {
    let (mut store, id) = courses();
    let lait = store.add_item(&id, "Lait", None).unwrap().id;
    store.set_checked(&lait, true).unwrap();
    assert_eq!(store.clear_checked(&id).unwrap(), std::slice::from_ref(&lait));
    assert!(texts(&store, &id).is_empty());
    store.restore_item(&lait).unwrap();
    assert_eq!(texts(&store, &id), ["Lait"]);

    store.delete_list(&id).unwrap();
    assert!(store.lists().unwrap().is_empty());
    assert!(matches!(store.list(&id), Err(Error::NotFound)));
    store.restore_list(&id).unwrap();
    assert_eq!(store.lists().unwrap().len(), 1);
}

#[test]
fn lists_can_be_reordered() {
    let (mut store, first) = courses();
    store.create_list("Matin", ListKind::Routine, "orange", "sun").unwrap();
    store.move_list(&first, 1).unwrap();
    let names: Vec<_> = store.lists().unwrap().into_iter().map(|l| l.name).collect();
    assert_eq!(names, ["Matin", "Courses"]);
}
