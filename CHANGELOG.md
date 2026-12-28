# Journal des versions

Toutes les évolutions notables de l'appli. Format inspiré de [Keep a Changelog](https://keepachangelog.com/fr/1.1.0/), versions [SemVer](https://semver.org/lang/fr/).
La section « Non publié » sert de notes de version : `scripts/release.sh` la reprend pour les stores (500 caractères au plus), en français puis, après une ligne `<!-- en -->`, en anglais.

## [Non publié]

- Fréquence de synchro au choix dans les réglages : 1 h, 2 h, 6 h, 24 h ou manuel seulement.

<!-- en -->

- Sync frequency can be chosen in settings: 1 h, 2 h, 6 h, 24 h or manual only.

## [0.2.0] - 2026-12-18

- Interface en anglais : elle s'affiche en anglais quand le téléphone n'est pas réglé en français.

<!-- en -->

- English interface: shown in English when the phone is not set to French.

## [0.1.0] - 2026-12-17

Première version publique.

- Synchronise les carnets d'adresses de Nextcloud ou de tout serveur CardDAV avec les contacts du téléphone.
- Dans les deux sens, sans rien perdre des champs que le téléphone ne connaît pas.
- Choix des carnets, carnets partagés, création du carnet s'il manque.
