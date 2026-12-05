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
