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

Copie des modèles et remise à zéro des routines arrivent à l'étape 4 : ne pas afficher de bouton pour elles.

## Rappels

### Programmer les alertes

L'app remplace toutes ses alertes en attente par le résultat de `upcoming_alerts(fuseau du téléphone, maintenant, limite)`.
Limite : 60 sur iOS, où le système plafonne les alertes en attente, et 60 aussi sur Android.

Elle le refait :

- après chaque modification d'une liste, d'un élément ou d'un rappel ;
- à l'ouverture de l'app, et après « Fait » ou « Plus tard » ;
- au changement de fuseau ou d'heure, et sur Android après un redémarrage, une mise à jour de l'app ou une nouvelle autorisation d'heure exacte ;
- sur Android, à chaque alerte reçue, pour prolonger les répétitions.

L'identifiant d'une alerte est `reminder_id` suivi de `occurrence`.

### Contenu d'une alerte

| Cible | Titre | Texte |
| --- | --- | --- |
| Élément | `item_text` | `list_name` |
| Liste | `list_name` | « C'est l'heure » |

- Toucher l'alerte ouvre la liste.
- **Fait** appelle `complete_occurrence`.
- **Plus tard** appelle `snooze_occurrence`, 30 minutes après l'appui.
- Les deux boutons agissent sans ouvrir l'app et retirent l'alerte affichée.

### Écran de rappel

Accessible depuis l'édition d'un élément et le menu d'une liste : date, heure, répétition (jamais, chaque jour, tous les N jours, jours de la semaine, chaque mois), et suppression. La ligne visée montre une cloche avec la prochaine échéance, lue par `next_alerts`.

L'app demande l'autorisation d'envoyer des notifications au premier rappel enregistré, jamais au lancement. En cas de refus, le rappel est gardé et un message mène aux réglages. Sur Android, l'heure exacte (`SCHEDULE_EXACT_ALARM`) se demande au même moment ; sans elle, l'alerte est programmée de façon approximative et l'écran le dit.
