# Contacts (MyOwn)

[![CI](https://github.com/Pavliin/myown-contacts/actions/workflows/ci.yml/badge.svg)](https://github.com/Pavliin/myown-contacts/actions/workflows/ci.yml)

Synchronise les carnets d'adresses d'un serveur **CardDAV** (Nextcloud, Radicale, Baïkal, SOGo,
Fastmail…) avec le carnet d'adresses du téléphone. Conçue d'abord pour Nextcloud, dans le cadre de
[MyOwn](https://github.com/Pavliin/MyOwn).
Ce n'est pas une appli de contacts de plus : les contacts arrivent dans l'appli Contacts du
téléphone, sous un compte « MyOwn ». Ils servent donc aussi pour les appels, les SMS, les
messageries et le courriel, et restent les mêmes que sur le serveur (web, webmail branché sur le même carnet…).

- **Dans les deux sens** : une modification faite sur le téléphone part tout de suite vers Nextcloud ;
  une modification faite ailleurs (web, webmail, autre téléphone) arrive à la synchro suivante (toutes
  les 2 heures par défaut, réglable de 1 h à 24 h ou manuel, ou avec « Synchroniser » dans l'appli).
- **Rien n'est perdu** : la vCard d'origine est gardée et seuls les champs modifiés sur le téléphone
  y sont remplacés. Les profils sociaux, libellés personnalisés et champs inconnus restent intacts.
- **Conflits** : si un contact a changé sur le serveur pendant qu'on le modifiait sur le téléphone,
  les champs du téléphone sont réappliqués sur la version du serveur, sans écraser le reste.
- **Une erreur n'arrête pas tout** : un contact refusé par le serveur ou par le téléphone est réessayé à chaque
  synchro, et l'appli le montre avec la raison. Seuls un accès refusé, une coupure ou une maintenance arrêtent la synchro.
- **Choix des carnets** : tous les carnets de l'utilisateur sont synchronisés par défaut, y compris les
  carnets partagés. Avec Nextcloud, les carnets qu'il génère (« Comptes de l'instance », « Contactés récemment »)
  sont proposés mais décochés. Un carnet en lecture seule ne peut pas être modifié depuis le téléphone :
  une modification y est annulée par la version du serveur.
- **Carnet décoché** : ses modifications en attente sont envoyées, puis ses contacts quittent le téléphone. Si un
  envoi échoue, le contact reste jusqu'au prochain essai. **Carnet disparu du serveur** (supprimé, ou partage retiré) :
  ses contacts quittent le téléphone, sauf ceux modifiés et pas encore envoyés, qui rejoignent le carnet des nouveaux contacts.
- **Accès révoqué** : une notification prévient, et « Se reconnecter » garde les contacts et leurs modifications en attente.
- **Photos** : au-delà de 400 Ko, le téléphone reçoit une copie réduite. L'original reste sur le serveur tant que la
  photo n'est pas changée sur le téléphone.
- **Nouveaux contacts** : créés sur le téléphone avec le compte MyOwn, ils vont dans le carnet choisi
  (« Contacts » par défaut). S'il manque (Nextcloud ne le crée qu'à la première visite du web, Radicale n'en crée aucun), l'appli le crée.
- **Déconnexion** : le compte MyOwn est retiré, Android efface ses contacts du téléphone. Rien n'est supprimé sur le serveur.

Champs synchronisés : nom (préfixe, prénom, deuxième prénom, nom, suffixe), surnom, société,
service, poste, téléphones, courriels, adresses, sites web, note, anniversaire (avec ou sans
année), autres dates (mariage, libellé libre), relations (conjoint, enfant…), groupes et photo.
Les **groupes** du téléphone sont les catégories de la vCard, les mêmes que dans Nextcloud. Groupes, dates et relations
s'affichent et se modifient dans les applis Contacts qui les prennent en charge ; certaines les cachent hors compte Google.

## Serveurs compatibles

| Serveur | État |
|---|---|
| Nextcloud | Utilisée au quotidien (Nextcloud 35). Connexion dans le navigateur, carnets partagés. |
| Radicale | Testée (3.9) : connexion, création du carnet, synchro dans les deux sens. |
| Baïkal | Testée (0.10.1), adresse `https://serveur/dav.php/` : connexion, création, modification et suppression dans les deux sens. |
| SOGo | Testée (5.12), adresse `https://serveur/SOGo/dav/` : connexion, création, modification et suppression dans les deux sens. |
| Autre serveur CardDAV | Devrait fonctionner s'il suit les RFC (découverte RFC 6764, `sync-collection`, `addressbook-multiget`). Retours bienvenus dans les *issues*. |

## Fonctionnement

Mécanisme standard d'Android (compte + adaptateur de synchro), comme DAVx⁵ :

- `sync/Accounts.kt` : le compte « MyOwn » (sans secret ; le mot de passe d'appli reste chiffré
  dans l'appli, par la clé du Keystore).
- `sync/ContactsSyncer.kt` : envoi des fiches modifiées (`DIRTY`), puis `sync-collection` et
  `addressbook-multiget` des cartes changées. Toutes les écritures sont conditionnelles (ETag).
- `sync/LocalContacts.kt` : correspondance entre une vCard et les lignes du carnet Android.
  Colonnes : `SOURCE_ID` = chemin de la carte, `SYNC1` = carnet, `SYNC2` = ETag, `SYNC3` = repère photo,
  `SYNC4` = version des champs écrits.
- La lecture et l'écriture des vCard 3.0/4.0 sont dans la bibliothèque commune (`app.myown.core.vcard`).

## Construire

La bibliothèque commune est le sous-module `core/`, figé sur un commit :

```bash
git clone --recurse-submodules https://github.com/Pavliin/myown-contacts.git
```

Pour travailler aussi sur la bibliothèque, la cloner à côté : `../myown-android-core` est alors
utilisée à la place du sous-module.

Pré-requis : JDK 17 et SDK Android (plateforme 36). Créer `local.properties` avec `sdk.dir=/chemin/vers/Android/Sdk`.

```bash
./gradlew :app:assembleRelease        # APK dans app/build/outputs/apk/release/
adb install -r app/build/outputs/apk/release/app-release.apk
```

Construit localement sans clé de publication, l'APK est signé avec la clé de débogage : il s'installe
tel quel. Les APK des [Releases](https://github.com/Pavliin/myown-contacts/releases) sont signés avec
la clé de publication.

Les tests simulent le serveur et le téléphone : `./gradlew :app:testDebugUnitTest`. Ceux du vrai carnet
d'adresses demandent un émulateur ou un téléphone branché : `./gradlew :app:connectedDebugAndroidTest`
(la CI les lance dans un émulateur).

Pour essayer un vrai serveur, avec un compte jetable : renseigner `MYOWN_CARDDAV_URL`, `MYOWN_CARDDAV_USER` et
`MYOWN_CARDDAV_PASSWORD`, puis `./gradlew :app:testDebugUnitTest --tests '*RealServerTest'`.

## Connexion

Au premier lancement, saisir l'adresse du serveur, puis :

- **Nextcloud** : « Se connecter » ouvre la connexion dans le navigateur (SSO compris). Nextcloud crée un mot de passe d'appli propre à l'appli, révocable dans Paramètres → Sécurité.
- **Autre serveur CardDAV** : « Autre serveur, ou connexion par mot de passe », puis identifiant et mot de passe. L'adresse peut être celle du serveur ou son adresse CardDAV complète (découverte standard, `/.well-known/carddav`). Le mot de passe est gardé chiffré par le Keystore du téléphone.

Il faut ensuite autoriser l'accès aux contacts. L'appli ne lit que les contacts de son propre compte : ceux de
Google ou de la carte SIM ne sont ni lus ni envoyés.

## Versions et installation

- Notes de version : [CHANGELOG.md](CHANGELOG.md). APK signés dans les
  [Releases](https://github.com/Pavliin/myown-contacts/releases).
- Préparer une version : `scripts/release.sh X.Y.Z`, puis `git push origin master vX.Y.Z`.
- Cloner avec la bibliothèque commune : `git clone --recurse-submodules` (sous-module `core/`, figé
  sur un commit). Un clone voisin `../myown-android-core`, s'il existe, est utilisé à sa place.
- Réponses aux formulaires de Google : [docs/play-console.md](docs/play-console.md).
- [Politique de confidentialité](https://github.com/Pavliin/myown-android-core/blob/master/CONFIDENTIALITE.md) :
  aucune donnée collectée.

## Licence

AGPL-3.0.
