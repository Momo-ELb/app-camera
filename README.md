# App caméra

App caméra Android pour le Xperia 1 VIII, écrite en Kotlin. Le projet avance par milestones, de M0 à M9.

## M1, Socle et Photo

L'app elle-même : l'écran unique, les objectifs et le zoom, le focus au toucher, les visages, le verrouillage AF et AE, le
flash, le retardateur, la rafale, la touche photo, le niveau, les grilles, les QR codes et les réglages. En français, en
néerlandais et en anglais, et lisible par TalkBack.

1. Installer `Camera-<version>.apk` depuis la dernière [release](../../releases).
2. L'ouvrir, autoriser la caméra, photographier. Les photos arrivent dans la galerie du téléphone.

L'app n'a pas accès à Internet. Elle demande moins de gestes que l'app d'origine : 42 contre 62 sur vingt tâches courantes
(`docs/M1-GESTES.md`).

## M0, Diagnostic

Terminé. Une petite app qui interroge le téléphone : caméras, RAW en continu, pose maximale, 48 MP, 4K à 120 fps, HLG,
rafale et commandes privées du fabricant. Elle répond à 32 questions, dont dépendent les choix des milestones suivantes.

1. Installer `Diagnostic-camera-<version>.apk` depuis la dernière [release](../../releases) qui le contient.
2. Faire les quelques gestes demandés, puis caler le téléphone debout, objectifs vers une pièce éclairée (environ 10 minutes).
3. Partager le rapport.

Une nouvelle version garde les réponses déjà obtenues et ne repose que les questions qui en ont besoin.

Le diagnostic n'a pas accès à Internet non plus : le rapport ne sort du téléphone que si on le partage.

## Développer

```bash
./gradlew testDebugUnitTest          # tests unitaires, de spécification et d'écran
./gradlew :app:connectedDebugAndroidTest         # de vraies photos, sur un émulateur Android 16
./gradlew :diagnostic:connectedDebugAndroidTest  # le diagnostic complet
./gradlew assembleDebug
```

Conventions, architecture et pièges : `CLAUDE.md`. Déroulement des tests et lecture du rapport : `docs/M0-DIAGNOSTIC.md`.
Ce que la caméra du téléphone accepte, et ce qui la bloque : `docs/XPERIA-1-VIII.md`.

La police Barlow est sous licence OFL et le modèle de visages BlazeFace sous licence Apache 2.0 (`app/src/main/assets/licenses`).
