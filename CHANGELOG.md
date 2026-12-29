# Journal des versions

Toutes les évolutions notables de l'appli. Format inspiré de [Keep a Changelog](https://keepachangelog.com/fr/1.1.0/), versions [SemVer](https://semver.org/lang/fr/).
La section « Non publié » sert de notes de version : `scripts/release.sh` la reprend pour les stores (500 caractères au plus), en français puis, après une ligne `<!-- en -->`, en anglais.

## [Non publié]

## [0.3.0] - 2026-12-29

- Groupes, dates (mariage…) et relations synchronisés dans les deux sens.
- Une fiche en erreur n'arrête plus les autres : l'appli montre les contacts non synchronisés et pourquoi.
- Accès refusé : une notification prévient, et « Se reconnecter » ne retire rien du téléphone.
- Décocher un carnet envoie d'abord ses modifications.
- Les grandes photos arrivent réduites ; l'original reste sur le serveur.
- Fréquence de synchro au choix.

<!-- en -->

- Groups, dates (anniversary…) and relationships sync both ways.
- One failing contact no longer stops the others: the app lists contacts not synced and why.
- Access refused: a notification tells you, and "Sign in again" removes nothing from the phone.
- Unticking an address book first sends its changes.
- Large photos arrive reduced; the original stays on the server.
- Sync frequency can be chosen.

## [0.2.0] - 2026-12-18

- Interface en anglais : elle s'affiche en anglais quand le téléphone n'est pas réglé en français.

<!-- en -->

- English interface: shown in English when the phone is not set to French.

## [0.1.0] - 2026-12-17

Première version publique.

- Synchronise les carnets d'adresses de Nextcloud ou de tout serveur CardDAV avec les contacts du téléphone.
- Dans les deux sens, sans rien perdre des champs que le téléphone ne connaît pas.
- Choix des carnets, carnets partagés, création du carnet s'il manque.
