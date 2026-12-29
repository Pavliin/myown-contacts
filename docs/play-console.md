# Réponses pour la Play Console (Contacts)

À copier dans la Console. Les règles de Google citées ont été consultées le 28 décembre 2026.
Le pas à pas (clés, test fermé, envoi) est dans la
[procédure commune](https://github.com/Pavliin/myown-android-core/blob/master/docs/procedure-play-console.md).

## Ce que fait l'appli, vérifié dans le code

| Donnée | Où elle va | Où elle est gardée |
|---|---|---|
| Adresse du serveur, identifiant, mot de passe d'application (ou mot de passe) | Au serveur choisi par la personne, en HTTPS | Sur le téléphone ; mot de passe chiffré par le Keystore |
| Contacts du compte « MyOwn » : tous leurs champs, photo, groupes, dates et relations compris | Au même serveur | Carnet d'adresses du téléphone, et copie des vCard dans l'espace privé de l'appli |
| Nom des contacts en échec, et raison | Nulle part | Réglages privés de l'appli, remplacés à chaque synchro |

Les contacts des autres comptes (Google, carte SIM) ne sont ni lus ni envoyés : chaque requête de
`LocalContacts.kt` porte sur le compte « MyOwn » ou sur une de ses fiches. Un essai dans l'émulateur vérifie
qu'une fiche hors du compte reste intacte. La déconnexion efface les contacts du téléphone, les vCard et
les réglages. L'appli est exclue des sauvegardes d'Android.

Aucune bibliothèque de publicité, de mesure ou de rapport de plantage. Rien ne va au développeur.

## Autorisations du manifeste

| Autorisation | Usage |
|---|---|
| `INTERNET`, `ACCESS_NETWORK_STATE` | Synchroniser avec le serveur |
| `READ_CONTACTS` | Lire les contacts du compte « MyOwn » modifiés sur le téléphone, pour les envoyer au serveur |
| `WRITE_CONTACTS` | Ranger les contacts du serveur dans le carnet du téléphone, sous ce compte |
| `READ_SYNC_SETTINGS`, `WRITE_SYNC_SETTINGS`, `READ_SYNC_STATS` | Fréquence et état de la synchro |
| `POST_NOTIFICATIONS` | Prévenir quand il faut se reconnecter |
| `RECEIVE_BOOT_COMPLETED` | Vient de la bibliothèque commune (rappels des autres applis), sans usage ici |

## Formulaires

**Politique de confidentialité** :
`https://github.com/Pavliin/myown-android-core/blob/master/CONFIDENTIALITE.md`

**Annonces** : non. **Identifiant publicitaire** : non. **Actualités, santé, finance, administration** : non.
**Public cible** : 18 ans et plus ; n'attire pas les enfants.

**Accès aux contacts**, fonctions « Gestion des contacts » et « Sauvegarde et restauration », et à la question
de savoir pourquoi le sélecteur de contacts ne suffit pas :

> MyOwn Contacts is a CardDAV sync adapter. Its only purpose is to keep the user's own address books,
> stored on a server they choose (for example their Nextcloud), in sync with the phone's address book,
> in both directions, so that calls, messages and email show the right names.
>
> READ_CONTACTS is used to find contacts of the app's own "MyOwn" account that the user edited, added or
> deleted on the phone, and send those changes to the user's server. WRITE_CONTACTS is used to create,
> update and delete contacts of that same account when they change on the server.
>
> The Contact Picker returns a one-time copy of the contacts a user selects. It cannot write to the address
> book, detect changes made later, or run in the background, so two-way sync is impossible with it.
> Contacts belonging to other accounts (Google, SIM card, other apps) are never read or sent.

Règle et calendrier ([accès aux contacts](https://support.google.com/googleplay/android-developer/answer/16935362)) :
les applis qui visent Android 17 (API 37) ne pourront demander `READ_CONTACTS` que si le sélecteur ne suffit
pas. La gestion des contacts et la sauvegarde font partie des usages admis. Déclaration demandée dans la
Console depuis septembre 2026, mise en conformité pour le 27 janvier 2027. L'appli vise aujourd'hui l'API 36.

**Sécurité des données** : « L'application collecte-t-elle ou partage-t-elle des données ? » : **Non**.

Pourquoi : pour Google, « collecter » veut dire envoyer des données hors du téléphone, ce que fait une
synchronisation. Mais sa foire aux questions dit qu'un envoi choisi par la personne vers **son propre**
stockage en ligne, auquel le développeur n'a jamais accès, n'a en général pas à être déclaré
([Sécurité des données](https://support.google.com/googleplay/android-developer/answer/10787469)).
L'aide ne cite pas le cas d'un serveur personnel : c'est notre lecture. Si l'examen la conteste,
déclarer : *Contacts → Contacts*, collectés, non partagés, obligatoires, usage « Fonctionnement de
l'application », chiffrés en transit.

**Classification du contenu** : catégorie « Toutes les autres », non à toutes les questions. Interaction
entre utilisateurs : non. Position partagée : non. Achats : non.

**Accès à l'application** : « Certaines fonctionnalités sont restreintes », puis :

> Name: Demo account
> The app needs a CardDAV server. A demo account with fictitious contacts is provided below.
> 1. Open the app. Tap “Other server, or sign in with a password”.
> 2. Enter the server address, user name and password given in this form.
> 3. Tap “Allow access” and allow contacts: this is the use of READ_CONTACTS and WRITE_CONTACTS.
> 4. When the sync has finished, tap “Open my contacts”: the demo contacts are in the phone's Contacts app.
> 5. Edit one of them (account “MyOwn”), then go back to the app: it shows “1 sent”.
> 6. To sign out: Settings > Sign out. Android removes the demo contacts from the phone.

Compte de démonstration à préparer avant l'envoi : un utilisateur dédié, sans droit d'administration,
sans double authentification ni partage, avec quelques contacts inventés. Son adresse et son mot de passe
se saisissent **uniquement dans la Console**, jamais dans ce dépôt.

## Écarts avec la politique de confidentialité

- Elle réserve les **notifications** à Agenda, Tâches et Notes : ajouter Contacts, qui prévient maintenant
  quand il faut se reconnecter. À corriger avant de publier cette version.
- Le reste correspond au code.
