# Couteau Suisse pour téléphone Android

Le module `telephone` ouvre la version téléphone de Couteau Suisse. Il utilise
Google Play Billing pour l’accès de 365 jours. Le module `autoradio` reste un
produit distinct.

## Construire

Utiliser le JDK 17, Gradle 8.13 et le SDK Android 36.

```sh
gradle :telephone:assembleDebug :telephone:bundleRelease :telephone:lintRelease
```

Le fichier APK debug sert à installer une version de test. L’AAB release est
non signé si les variables `CS_PLAY_KEYSTORE`, `CS_PLAY_STORE_PASSWORD`,
`CS_PLAY_KEY_ALIAS` et `CS_PLAY_KEY_PASSWORD` sont absentes. Quand une clé
d’import a été choisie, transmettre ces variables par l’environnement de build
privé puis reconstruire l’AAB. Ne jamais ajouter la clé ni les mots de passe au dépôt.

## Préparer le paiement

- Identifiant du package `com.stevesuzon.couteausuisse`.
- Produit à achat unique `couteau_suisse_acces_365_jours`, une seule option d’achat.
- Prix de lancement 14,99 € pour 365 jours sans renouvellement automatique.
- Les modules serveur `src/google-play-access.mjs`, `src/google-play-purchase.mjs`
  et `src/play-public-pages.mjs` sont raccordés dans le Worker de production.
- Utiliser un compte de service autorisé sur ce package pour la vérification des
  achats et la consommation. La valeur JSON du compte de service est stockée
  dans le secret `GOOGLE_PLAY_SERVICE_ACCOUNT`. Utiliser une valeur aléatoire
  distincte et stable pour `GOOGLE_PLAY_ACCOUNT_SECRET`.
- Activer `GOOGLE_PLAY_ENABLED=1` avec une configuration de test. La variable
  `GOOGLE_PLAY_ALLOW_TEST=1` permet les achats avec les cartes de test Google sur
  un environnement de test. Laisser le bouton désactivé tant que le produit et
  son traitement ne sont pas validés.
- Tester la confirmation, le paiement en attente, l’annulation, la relance de
  l’application, les doublons, les comptes à vie et le cumul avec un abonnement
  existant. Valider aussi le rapprochement des achats remboursés après livraison
  avant d’ouvrir les achats payants.

## Liens publics

- Confidentialité à `/confidentialite.html`
- Suppression du compte à `/suppression-compte.html`

Préparer les captures Android à partir du compte de démonstration et fournir
l’accès de vérification à Google. Le code d’accès web existant reste accessible
depuis le parcours d’abonnement dans le module téléphone.

## Publicité pour les comptes gratuits

Le serveur doit confirmer que le compte est connecté, sans accès premium et
sans statut administrateur. Les annonces se placent dans un emplacement séparé
en bas de l’accueil, des jours gratuits ou des marchés à proximité.
Les écrans de connexion, de paiement et de documents gardent tout l’espace.
La bannière est masquée si l’état de l’abonnement est inconnu.

La variante debug utilise les identifiants de test officiels. La variante
release garde les annonces désactivées tant que les deux identifiants
`CS_ADMOB_APP_ID` et `CS_ADMOB_BANNER_ID` ne sont pas fournis. Configurer le
message de consentement AdMob pour l’Espace économique européen avant de tester
un bloc réel. Mettre à jour la déclaration publicitaire, la fiche Sécurité des
données et la page de confidentialité lors de l’activation des annonces réelles.

## Annonce facultative dans « Bénéficier de jours gratuits »

Une annonce regardée donne 1 jour sans abonnement et 5 jours avec abonnement.
La personne peut regarder une annonce à nouveau après 24 h ou 120 h selon le
gain précédent. Le compte à vie et le compte administrateur sont exclus.

Pour la production, configurer un bloc récompensé dans AdMob et fournir
`CS_ADMOB_REWARD_ID` en plus des autres identifiants. Le nom de la récompense
AdMob est `acces_couteau_suisse`, quantité 1. Le nombre de jours est choisi
par Couteau Suisse en fonction du compte. L’URL SSV est
`https://couteau-suisse.appli-suzon.workers.dev/api/reward-ad/ssv`.
Configurer le Worker avec le même identifiant dans `ADMOB_REWARD_UNIT` et
n’activer `ADMOB_REWARD_ENABLED=1` qu’une fois le test de la confirmation signé
validé. Le compte reçoit les jours après cette confirmation.
