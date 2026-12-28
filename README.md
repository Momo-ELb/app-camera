# App caméra

App caméra Android pour le Xperia 1 VIII, écrite en Kotlin. Le projet avance par milestones, de M0 à M9.

## M0, Diagnostic

Terminé. Une petite app qui interroge le téléphone : caméras, RAW en continu, pose maximale, 48 MP, 4K à 120 fps, HLG,
rafale et commandes privées du fabricant. Elle répond à 32 questions, dont dépendent les choix des milestones suivantes.

1. Installer `Diagnostic-camera-<version>.apk` depuis la dernière [release](../../releases).
2. Faire les quelques gestes demandés, puis caler le téléphone debout, objectifs vers une pièce éclairée (environ 10 minutes).
3. Partager le rapport.

Une nouvelle version garde les réponses déjà obtenues et ne repose que les questions qui en ont besoin.

L'app n'a pas accès à Internet : le rapport ne sort du téléphone que si on le partage.

## Développer

```bash
./gradlew testDebugUnitTest          # tests unitaires, de spécification et d'écran
./gradlew connectedDebugAndroidTest  # le diagnostic complet, sur un émulateur Android 16
./gradlew assembleDebug
```

Conventions, architecture et pièges : `CLAUDE.md`. Déroulement des tests et lecture du rapport : `docs/M0-DIAGNOSTIC.md`.
Ce que la caméra du téléphone accepte, et ce qui la bloque : `docs/XPERIA-1-VIII.md`.

La police Barlow est sous licence OFL (`diagnostic/src/main/assets/licenses`).
