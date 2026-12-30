# Fiches des boutiques

Textes prêts à coller. Les limites sont celles d'App Store Connect et de Google Play.

## Commun

- **Nom** (30) : TempoMoi
- **Catégorie** : Productivité
- **Prix** : gratuit
- **Langue** : français
- **Règles de confidentialité** : https://github.com/celidur/TempoMoi/blob/main/docs/publication/CONFIDENTIALITE.md
- **Assistance** : https://github.com/celidur/TempoMoi/issues

### Description (4 000)

```text
TempoMoi réunit vos listes, vos routines et vos rappels dans une app rapide et simple.

LISTES
Courses, bagages, choses à faire : ajoutez un élément, sa quantité ou une note, puis cochez. Tout se réordonne d'un geste, et une suppression s'annule.

MODÈLES
Préparez votre valise une seule fois. Chaque voyage part d'une copie neuve, et le modèle reste intact.

ROUTINES
Matin, ménage, sport : les cases se remettent à zéro toutes seules, à l'heure où votre journée commence.

RAPPELS ET ALARMES
Une fois, chaque jour, certains jours de la semaine, tous les quelques jours ou chaque mois. Pour ce qui compte vraiment, choisissez une alarme, qui sonne même en silencieux. « Plus tard » la reporte de 30 minutes.

AUJOURD'HUI
Un seul écran montre ce qui est en retard, vos routines et la suite de la journée.

MODE JEU, SI VOUS VOULEZ
Gagnez des points, battez le boss du jour et offrez-vous vos propres récompenses. Il est désactivé au départ.

VOS DONNÉES RESTENT CHEZ VOUS
Pas de compte, pas de publicité, pas de connexion. Exportez et importez vos données quand vous le souhaitez.
```

Sur l'App Store, ajouter : « Les alarmes demandent iOS 26 ou plus récent. »

## App Store

- **Sous-titre** (30) : Listes, routines et rappels
- **Texte promotionnel** (170) : Vos courses, vos valises et vos routines au même endroit, avec des rappels qui savent se faire entendre. Sans compte ni publicité.
- **Mots-clés** (100) : courses,valise,tâches,todo,habitudes,alarme,planning,organisation,checklist,ménage,agenda
- **Confidentialité de l'app** : « Données non collectées »
- **Captures** : iPhone 1206 × 2622 (obligatoire) et iPad 13 pouces 2064 × 2752 (obligatoire, car l'app s'installe sur iPad)
- **Note pour l'examen** : L'app fonctionne sans compte. Pour essayer une alarme : créer une liste, ajouter un élément, toucher « i », « Rappel », activer « Alarme » et choisir l'heure dans deux minutes.

## Google Play

- **Description courte** (80) : Listes, routines et rappels, sans compte. Vos données restent sur le téléphone.
- **Sécurité des données** : aucune donnée collectée ni partagée
- **Publicité** : non
- **Images** : icône 512 × 512, bannière 1024 × 500, captures de téléphone
- **Autorisations à déclarer** : voir la fin de la section « Alarmes » de `docs/INTERFACE.md`

## Construire les versions

- **Android** : `scripts/android.sh`, puis `cd android && ./gradlew bundleRelease` avec `TEMPOMOI_KEYSTORE`, `TEMPOMOI_KEYSTORE_PASSWORD`, `TEMPOMOI_KEY_ALIAS` et `TEMPOMOI_KEY_PASSWORD`. La clé ne va jamais dans le dépôt, et il faut en garder une copie sûre.
- **iPhone** : `scripts/ios.sh`, `xcodegen`, puis « Product > Archive » dans Xcode avec le compte Apple de l'abonnement.
- Augmenter `versionCode` et `CURRENT_PROJECT_VERSION` à chaque envoi.
