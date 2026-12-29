# App caméra

App caméra de Mohamed pour le Xperia 1 VIII (version asiatique) : une ergonomie simple, un mode Auto fondé sur les images
RAW et un mode Manuel complet. Le nom définitif n'est pas choisi.

- Plan et recensement des fonctions : https://claude.ai/artifact/SiEc8iiE6f5NkTrCHvgpiU
- Maquettes : https://claude.ai/artifact/8zFYfUpASVrGsc2NmYnXWd (une page par milestone)

## Modules

- `app/` : l'app photo, depuis M1. Package `be.elbejjati.camera`, minSdk 36.
- `diagnostic/` (M0) : app de mesure, jamais publiée. Package `be.elbejjati.camera.diagnostic`, minSdk 36.

Avant d'écrire du code caméra : `docs/XPERIA-1-VIII.md`. Il donne les mesures du téléphone et les demandes qui le bloquent.

## Règles du projet

- Kotlin, AGP 9.5.x (Kotlin intégré), Compose, MVVM + Hilt, dernières versions stables. Kotlin reste en 2.4.x tant que Hilt
  ne prend pas en charge 2.5.
- Droits : aucun code, visuel ou profil de couleurs du fabricant n'est repris. L'app demande au téléphone la liste de ses
  commandes privées ; le dépôt n'en nomme que celles qu'il faut envoyer ensemble. Ne pas y ajouter de liste relevée
  ailleurs. Le code GPL-3.0 de ProCam n'est pas copié.
- Textes : anglais par défaut, français (tutoiement) et néerlandais ; jamais de texte en dur. Les termes techniques restent
  en anglais (tone curve, bracketing, anti-flicker).
- Accessibilité : chaque réponse est lue d'un seul trait par TalkBack ; aucune information n'est donnée par la couleur seule.
- Chaque milestone : maquettes, code, tests (unitaires, spécification, intégration, end-to-end), SonarQube, APK.

## L'app

```
model/      décisions pures, sans Android : zoom, objectifs, cadrage, niveau, macro, noms de fichiers, réglages en JSON
engine/     la caméra : ouverture, sessions, photo, rafale, visages, QR codes ; la chambre noire du mode Auto
data/       galerie, rafales gardées, réglages, capteurs, position, sons et vibrations, rapports de crash
di/         Hilt : le seul endroit où l'on choisit les vraies versions de engine/ et data/
ui/         état de l'écran, ViewModel et ses morceaux (focus, zoom, déclencheur, photo ouverte, messages)
  controls/    ce qu'on touche : réglettes, barre de réglages, déclencheur, modes
  viewfinder/  ce qu'on voit : aperçu, grilles, niveau, cadres, pastilles, gestes sur l'image
  review/      la photo ouverte à la place du viseur
  sheets/      les volets : réglages, « Plus », accueil, aides
```

- `ScreenState` est la seule vérité. La caméra en découle (`aim()`, `controls()`, `lookout()`) : aucun geste ne lui parle
  directement.
- `Camera2Engine` tourne dans une seule boucle, sur un seul fil. Elle rouvre la caméra après une panne et attend la vraie
  fermeture avant de rouvrir. Une photo demandée va au bout même si on quitte l'app.
- La caméra arrière combine trois objectifs, et change de l'un à l'autre sans arrêter l'image. Avec du RAW, elle ne le peut plus : l'app fait ses photos avec
  des images entières (`Layout.FULL`), demandées le temps d'une photo et jamais pendant un zoom (`Shooter`, `LensGate`). Une seule en route au
  changement d'objectif fige la caméra. Le selfie et un objectif imposé donnent du RAW, gardé en mémoire (`AUTO`).
- La session `FULL` est celle de la 0.1.2, à l'identique : ses flux, ses réglages et les traitements du téléphone. En changer quoi que ce soit se mesure
  d'abord sur le téléphone, avec le diagnostic.
- Une session acceptée peut ne rien envoyer. `Pulse` compte ses images, `Trials` retient ce que le téléphone n'a pas supporté. Toute
  nouvelle demande risquée passe par `Trials`, une à la fois : ce qui est nouveau est suspect avant ce qui marchait.
- Quand quelque chose ne va pas sur le téléphone : Réglages > Journal de la caméra > Partager.
- Le téléphone développe les images entières et annonce leur courbe de tons : l'app la défait (`ToneCurve`). Cette courbe est à lui : elle se lit dans
  chaque réponse, et ne s'écrit nulle part dans le dépôt.
- Si la caméra combinée ne les supporte pas, l'app ouvre elle-même chaque objectif (`Camera2Engine.offer`, `CameraInfo.parts`, choix dans
  `ScreenState.zoomed`). L'image s'arrête alors à chaque changement : `ZoomState.left` garde la dernière à l'écran, et `Controls.camera` évite
  que l'ancienne caméra reçoive les réglages de la nouvelle.
- Une commande se dessine une fois, dans le repère de `Lay` : `along`, de gauche à droite, et `across`, du viseur vers le bas.
  Couchée, elle tourne avec le téléphone. Ne pas écrire de version paysage à part.
- Un réglage de la barre se change au toucher, ou d'un seul geste (`Glide`). Les gestes sont comptés : `docs/M1-GESTES.md`.
- Google Lens reçoit une photo prêtée (`PhotoStore.lend`) : `google://lens` est réservé aux apps des fabricants.
- La réponse à un geste s'affiche là où il a été fait : sur l'image, ou sur le volet ouvert (`NoteKind.answers`).
- L'app n'a pas accès à Internet. Crashlytics n'est compilé que si `app/google-services.json` existe.
- Le modèle de visages (BlazeFace) et ses licences sont dans `app/src/main/assets`.
- Essais à faire sur le téléphone, et choix de M1 : `docs/M1-PHOTO.md`.

### Le mode Auto

- La photo Auto est faite par l'app, à partir d'images entières ou de RAW : `docs/M2-AUTO.md`. Sans elles, la photo JPEG du téléphone sert.
- Le moteur est en C++ (`app/src/main/cpp`), sans Android : il se teste sur un ordinateur.
  `cmake -S app/src/main/cpp -B build && cmake --build build && ctest --test-dir build`
- `Ring` garde les images de la caméra, `Moment` choisit celles de la photo, `Darkroom` les assemble et les développe. `Step` dit où elle en
  est : l'écran reçoit chaque étape, pas seulement la prise de vue.
- `RollStore` garde de quoi refaire les vingt dernières photos. Changer ce que contient un `Roll` change aussi `RollJson` et `MAGIC`.
- Une photo demandée va au bout même quand l'app se ferme : ce qui la fait tourne dans la portée `Lasting`, et `Backstage` prévient Android.
- Une image de la caméra se prête (`Lent`) : chaque emprunteur la rend. Un oubli bloque le flux au bout de quelques photos.
- Un réglage du rendu se juge sur de vraies rafales (`hdrplus.yml`), pas sur les scènes calculées.

## Le diagnostic

```
model/      questions, mesures, règles de décision (fonctions pures)
engine/     lanceur, carnet sur disque, rapport
camera/     ouverture, sessions, flux d'images, banc d'essai, encodeur
probes/     les tests eux-mêmes ; DiagnosticPlan donne leur ordre
phone/      ce que l'app demande à Android : identité, accessoires, partage
ui/         écran unique, ViewModel
```

- Un test (`Probe`) rend des mesures brutes en JSON, sans les juger. `Verdicts` les transforme en réponses : les mêmes
  mesures donnent toujours la même réponse, on peut donc la recalculer à partir d'un rapport reçu.
- Le carnet (`Journal`) est écrit avant et après chaque test. Un test commencé et jamais fini a fait tomber l'app ou le
  téléphone : il est noté CRASHED et sauté à la reprise.
- Ordre : les gestes de l'utilisateur, puis les tests automatiques. Ceux qui peuvent bloquer la caméra (48 MP, poses au-delà
  de la limite, ralenti) passent en dernier (`risky`) ; si elle ne s'ouvre plus, le diagnostic s'arrête.
- `FullStage` demande exactement ce que demande l'app. Un réglage ajouté à `Requests` s'y ajoute aussi.
- Une façon de mesurer qui change augmente la `revision` du test : l'app mise à jour ne redemande que ces réponses-là.
- Déroulement et lecture d'un rapport : `docs/M0-DIAGNOSTIC.md`.
- `Bench` change un seul réglage à la fois et revient à la normale après chaque essai. Un effet n'est retenu que s'il
  dépasse les variations naturelles de la scène et se répète au second essai.
- Une réponse du téléphone ne suffit pas : les expositions sont vérifiées sur les pixels, les poses longues au chronomètre.

## Tests et CI

- `build.yml`, à chaque push : lint, tests JVM, couverture, SonarQube (serveur jetable, sans jeton), APK, puis tests
  end-to-end sur un émulateur Android 16, et essai de l'APK livré. Sur `main` : release. Le diagnostic n'est repassé que s'il
  a changé.
- Sur une branche : `gh workflow run build.yml --ref <branche>`. Le journal du job `e2e app` contient les captures d'écran
  (`scripts/print_pictures.sh`).
- Tests de l'écran : `Bench` pour le ViewModel, `CameraAppTest` pour la vraie app avec une fausse caméra, `RealCameraTest` avec
  les caméras de l'émulateur. Un élément se retrouve par `TestTags`, jamais par son texte. `CameraAppTest.picture` capture ce que
  l'émulateur ne peut pas montrer ; ces images sont dans le journal du job `build`.
- Un APK d'essai depuis une branche : `gh workflow run build.yml --ref <branche> -f trial=true`. Il devient une pré-version.
- `security.yml` : secrets (gitleaks) et vulnérabilités des dépendances (OSV), sur `main` et chaque lundi.
- Le code qui parle à la caméra ou aux capteurs (`engine/` dans l'app, `camera/` et `probes/` dans le diagnostic) est exclu de
  la couverture JVM : les tests end-to-end l'exécutent sur de vraies sessions.
- L'espace de Claude n'a pas accès aux dépôts Maven : la compilation complète se fait dans la CI.
