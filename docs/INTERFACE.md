# Contrat entre le cœur Rust et les apps

L'interface exacte est dans `ffi/src/lib.rs`. Ce document fixe ce que les deux apps doivent faire pareil.

## Appels

- `Store.open(path)` ouvre la base `tempomoi.db` dans le dossier privé de l'app.
- Les appels sont synchrones. Les apps les lancent hors du fil d'affichage, un à la fois.
- Après une modification, l'app relit `lists()` ou `list(id)`. Elle ne recalcule ni l'ordre ni les compteurs.
- `list(id)` renvoie les éléments à faire, puis les éléments cochés. `move_item` compte seulement ceux à faire.
- Supprimer est toujours annulable avec `restore_list` et `restore_item`.

## Valeurs partagées

La base garde des noms neutres. Un nom inconnu s'affiche avec `blue` ou `list`.

| Couleur | Clair | Sombre |
| --- | --- | --- |
| `blue` | #2F6FDE | #7FA8F5 |
| `green` | #2E8B57 | #6CC592 |
| `orange` | #D9731A | #F2A35E |
| `red` | #D0453E | #F08A84 |
| `purple` | #7A54C7 | #B59AF0 |
| `gray` | #66707A | #A6AFB8 |

Icônes : `list`, `cart`, `suitcase`, `sun`, `home`, `heart`, `book`, `star`.

## Types de liste

| Valeur | Nom affiché | Couleur et icône par défaut |
| --- | --- | --- |
| `Simple` | Liste | `green`, `cart` |
| `Template` | Modèle | `blue`, `suitcase` |
| `Routine` | Routine | `orange`, `sun` |

## Écrans

1. **Listes** : icône, nom, « 2 sur 5 », ajout, modification, suppression annulable, ordre modifiable. Un état vide invite à créer une première liste.
2. **Détail** : champ d'ajout toujours visible, qui garde le clavier ouvert après chaque ajout. Cocher, modifier (texte, quantité, note), réordonner, glisser pour supprimer avec « Annuler ». Section « Terminés » avec « Effacer ».
3. **Édition d'une liste** : nom, type (à la création seulement), couleur, icône.

Copie des modèles, remise à zéro des routines et rappels arrivent aux étapes 3 et 4 : ne pas afficher de bouton pour eux.
