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

Les textes vouvoient partout.

1. **Listes** : icône, nom, « 2 sur 5 », ajout, modification, suppression annulable, ordre modifiable. Un état vide invite à créer une première liste.
2. **Détail** : champ d'ajout toujours visible, qui garde le clavier ouvert après chaque ajout. Cocher, modifier (texte, quantité, note), réordonner, glisser pour supprimer avec « Annuler ». Section « Terminés » avec « Effacer ».
3. **Édition d'une liste** : nom, type (à la création seulement), couleur, icône.

4. **Aujourd'hui** et **Réglages** : voir plus bas.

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

### Alarmes

Chaque rappel est une notification ou une alarme (`alarm`, faux par défaut). L'écran de rappel propose un interrupteur « Alarme », avec la phrase « Sonne même en silencieux. » Une ligne avec une alarme montre un réveil au lieu d'une cloche.

- Une alarme sonne en continu jusqu'à une réponse, pendant 10 minutes au plus.
- **Arrêter** coupe le son sans rien cocher : le rappel reste « En retard » dans « Aujourd'hui ». Un geste fait à moitié endormi ne doit pas valider une tâche.
- **Plus tard** reporte de 30 minutes, et sonne de nouveau comme une alarme. **Fait** est proposé là où le système laisse la place à un troisième bouton.
- Une alerte n'est jamais montrée deux fois, en alarme et en notification.
- Cocher l'élément, supprimer ou changer le rappel, ou répondre dans l'app coupe l'alarme en cours.
- L'autorisation se demande au premier rappel enregistré avec « Alarme ». Refusée, le rappel reste et devient une notification, et l'écran le dit.
- Une alarme échue depuis plus de 10 minutes (téléphone éteint) devient une notification ordinaire.

**iOS** : AlarmKit à partir d'iOS 26, avec `NSAlarmKitUsageDescription`. Avant iOS 26, l'interrupteur est masqué et une alarme reçue d'ailleurs est une notification. Si le système refuse une alarme de plus (`maximumLimitReached`), les plus lointaines attendent la prochaine reprogrammation, sous forme de notification. L'écran d'alarme a deux boutons, Arrêter et Plus tard. Trois règles ci-dessus changent, car l'app ne tourne pas quand l'alarme sonne :

- pas de limite de 10 minutes : l'alarme sonne jusqu'à une réponse, ou jusqu'à ce que le système la coupe ;
- pas de conversion en notification après un téléphone éteint : le rappel est « En retard » à l'ouverture de l'app ;
- une alarme garde un instant fixe : après un changement de fuseau, elle est recalée à l'ouverture de l'app.

**Android** : l'heure est posée avec `setAlarmClock`. Un service au premier plan de type `systemExempted`, permis aux apps autorisées à l'heure exacte, répète la sonnerie d'alarme du téléphone en `USAGE_ALARM` et vibre. Une notification insistante ne suffit pas : le son d'un autre message pourrait couper le sien. Deux alarmes à la même minute partagent une sonnerie, qui s'arrête avec la dernière réponse. Balayer ou toucher l'alarme l'arrête aussi. Après 10 minutes sans réponse, une notification silencieuse la remplace, avec Fait et Plus tard. Si le service est refusé, une notification insistante prend le relais ; elle disparaît après 10 minutes.

Pas de `USE_FULL_SCREEN_INTENT` : Google Play ne l'accorde d'office qu'aux réveils et aux apps d'appel. Pour la publication, Google Play demande de déclarer chaque autorisation de service au premier plan. Le type `systemExempted` est exempté de ses critères habituels, mais il faut prévoir, si la Play Console le demande pour `FOREGROUND_SERVICE_SYSTEM_EXEMPTED` : l'usage (faire sonner l'alarme choisie par la personne, jusqu'à sa réponse ou 10 minutes), l'effet d'une interruption (alarme manquée) et une vidéo de l'alarme.

## Modèles, routines et Aujourd'hui

### Remise à zéro

`reset_routines` s'appelle avant chaque lecture des listes ou de `today`, et avant de reprogrammer les alertes : à l'ouverture, au retour au premier plan, au changement de jour, d'heure ou de fuseau. Si l'app reste ouverte, elle se rafraîchit au début de la journée suivante.

- Une routine dont le rappel de liste se répète revient les jours de ce rappel. Les autres reviennent chaque jour.
- La journée commence à `day_start` (4 h par défaut), pas à minuit.
- Dans une routine, « Fait » coche l'élément. Ses alertes reprennent après la remise à zéro : l'app n'a rien à calculer. Un élément coché y garde sa cloche et son rappel, contrairement aux autres listes.
- Une app qui affiche elle-même les alertes manquées le fait avant `reset_routines`.

### Modèles

Le détail d'un modèle a un bouton visible « Utiliser ce modèle ». Il propose le nom du modèle, modifiable, appelle `copy_list`, puis ouvre la copie. Les cases d'un modèle ne servent pas : elles sont remplacées par une puce, et toucher un élément le modifie. L'écran Listes affiche « 2 éléments » au lieu de « 0 sur 2 ».

### Aujourd'hui

C'est l'écran d'accueil, à côté de « Listes », avec une navigation native entre les deux. Trois sections, masquées si elles sont vides :

1. **En retard** (`late`) : texte, liste, échéance, et boutons « Fait » et « Plus tard » (30 minutes).
2. **Routines** (`routines`) : progression « 2 sur 5 ». Une routine terminée est atténuée. Toucher ouvre la routine.
3. **Plus tard aujourd'hui** (`upcoming`) : heure, texte, liste. Toucher ouvre la liste.

Si tout est vide : « Rien de prévu aujourd'hui », avec un accès aux listes.

### Réglages

Accessible depuis « Aujourd'hui » : heure du début de journée (`day_start`, `set_day_start`), avec la phrase « Les routines se remettent à zéro à cette heure. » Reprogrammer les alertes après un changement.

**Thème** (`theme`, `set_theme`) : « Système », « Clair » ou « Sombre ». Il s'applique tout de suite, et dès le premier affichage au lancement, sans éclair de l'autre thème.

**Sauvegarde** : deux boutons.

- « Exporter mes données » écrit `export_backup` dans `TempoMoi-2026-12-30.json` (date du jour), puis ouvre l'enregistrement ou le partage du système. Dessous : « Le fichier n'est pas chiffré : gardez-le dans un endroit sûr. »
- « Importer un fichier » ouvre le sélecteur de fichiers du système, puis appelle `import_backup`. L'app refuse un fichier de plus de 20 Mo avant de le lire.
- L'import ajoute sans rien supprimer. Une liste absente ou supprimée revient comme dans le fichier. Dans une liste toujours présente, la version la plus récente de chaque élément gagne. Les réglages et la partie en cours du téléphone sont gardés s'ils existent.
- Le résultat s'affiche avec `ImportSummary` : « Ajouté ou mis à jour : 3 listes, 25 éléments et 2 rappels. », ou « Tout était déjà à jour. » Si `game`, ajouter « Votre partie a été reprise. »
- Erreurs : `InvalidBackup` « Ce fichier n'est pas une sauvegarde TempoMoi. », `NewerBackup` « Mettez d'abord l'app à jour : ce fichier vient d'une version plus récente. »
- Après un import : `reset_routines`, relecture, alertes reprogrammées, thème appliqué. Les alertes déjà passées au moment de l'import ne sonnent pas ; elles apparaissent dans « En retard ». S'il y a des rappels et que les notifications ne sont pas encore autorisées, l'app les demande.

## Mode jeu

Désactivé par défaut : sans lui, rien ne change à l'écran. Les règles, les points et le butin viennent du cœur ; les apps n'en calculent aucun.

- `game` s'appelle à chaque lecture, après `reset_routines`. Il termine aussi les jours passés.
- Une case cochée, ou « Fait », rapporte 10 points et frappe le boss. Décocher les reprend. Battre le boss donne 40 points, 80 un jour d'étude.
- Le boss mange 15 points par tâche manquante à la fin de la journée, pour trois jours au plus après une absence. Le jour où le jeu est activé ne coûte rien.
- Une journée du jeu commence à `day_start`, comme les routines.

### Personnalisation

Chaque partie se désactive seule ; son champ de `Game` vaut alors `None` et rien ne s'affiche.

| Réglage | Par défaut | Effet |
| --- | --- | --- |
| `goal` | 3 (1 à 20) | Tâches pour battre le boss |
| `boss`, `losses` | oui | Boss du jour, points mangés |
| `loot` | oui | Un boss battu sur cinq laisse un butin, jamais le jour de l'activation |
| `map`, `step_cost` | oui, 200 (50 à 500) | Carte et prix d'un pas |
| `guardians` | oui | Gardien sur la dernière case d'une zone |
| `stronger` | oui | Boss plus fort à chaque zone, dès le lendemain, trois niveaux au plus |
| `focus`, `focus_minutes` | oui, 25 (5 à 60) | Séance de concentration |
| `companion` | oui | Compagnon et son équipement |
| `rewards`, `study` | oui | Récompenses, grosses journées d'étude |

### Carte, butins, concentration, compagnon

- **Carte** : `advance` achète un pas, `undo_advance` l'annule. Une zone a cinq cases ; après les six zones nommées viennent les étages du château. Le boss ne fait jamais avancer.
- **Gardien** : il perd une vie par tâche faite depuis l'arrivée sur sa case, sur autant de jours qu'il faut : `5 × (goal + zone)`, zone 5 au plus. Il garde 150 points, et 50 de plus par zone.
- **Boss plus fort** : par niveau, une tâche, 10 points de butin et 5 points de morsure en plus.
- **Butins** : trésor (les points du boss doublés), bouclier (évite la prochaine morsure), potion (une tâche de moins le lendemain). Le tirage ne dépend que de la date : décocher puis recocher ne le change pas.
- **Concentration** : `start_focus` renvoie la fin ; l'app programme une notification à cette heure et relit `game`, qui donne alors deux points toutes les cinq minutes. `cancel_focus` ne donne rien.
- **Compagnon** : œuf, petit après 10 tâches, grand après 100. Un nom vide s'affiche « Compagnon ». Équipement : lunettes 100, chapeau 150, cape 300, épée 500, couronne 800. Chapeau et couronne ne se portent pas ensemble.

| `zone` | Nom | Couleur |
| --- | --- | --- |
| 0 | Prairie des Débuts | #9BDB6E |
| 1 | Forêt des Distractions | #3F9B5C |
| 2 | Marais de la Flemme | #5F8F86 |
| 3 | Montagnes du Report | #A9B6D6 |
| 4 | Volcan du Dernier Moment | #D9552F |
| 5 | Château de la Procrastination | #4B3B7C |

### Ce qui compte

| Liste | Par défaut | Avec le réglage inversé |
| --- | --- | --- |
| Routine | Tous ses éléments | Rien |
| Liste simple | Ses éléments avec rappel | Tous ses éléments |
| Modèle | Rien | Pas de réglage |

Le réglage (`list_in_game`, `set_list_in_game`) est un interrupteur dans la modification d'une liste, visible quand le jeu est activé.

### Écrans

1. **Réglages** : « Mode jeu », puis, s'il est activé, un réglage par partie du jeu (voir « Personnalisation »).
2. **Aujourd'hui** : carte du boss en haut, avec son nom, sa vie, les tâches restantes et les points menacés (`threat`). La toucher ouvre l'onglet « Jeu ». La même carte, plus petite, est en haut d'une liste qui compte en entier.
3. **Jeu** : troisième onglet, présent seulement si le jeu est activé. Compagnon et points, boss, carte, concentration, journée d'étude, récompenses.
4. **Compagnon** : feuille ouverte en touchant le compagnon. Nom, couleur, équipement.

- Quand `done_today` augmente, le boss tremble et « −1 » s'envole. Sans animation si le système les réduit.
- `bite` s'affiche dans « Aujourd'hui » jusqu'à ce que « Compris » appelle `dismiss_bite`.
- Prendre une récompense est annulable avec `cancel_purchase`. Elle est bloquée si les points manquent ou si `rewards_locked`.
- La journée d'étude demande une confirmation : elle dure jusqu'à la remise à zéro. Le bouton disparaît une fois le boss battu.

| `boss` | Nom | Couleur |
| --- | --- | --- |
| 1 | Baron Flemme | #C9184A |
| 2 | Comte Demain | #0A9396 |
| 3 | Dame Procrastine | #D00000 |
| 4 | Sire Scroll | #5A189A |
| 5 | Roi Canapé | #BC4749 |
| 6 | Capitaine Plus-Tard | #3D5A80 |
| 7 | Duc Oreiller | #7B2CBF |
