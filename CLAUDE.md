# App caméra

App caméra de Mohamed pour le Xperia 1 VIII (version asiatique) : une ergonomie simple, un mode Auto fondé sur les images
RAW et un mode Manuel complet. Le nom définitif n'est pas choisi.

- Plan et recensement des fonctions : https://claude.ai/artifact/SiEc8iiE6f5NkTrCHvgpiU
- Maquettes : https://claude.ai/artifact/8zFYfUpASVrGsc2NmYnXWd (une page par milestone)

## Modules

- `diagnostic/` (M0) : app de mesure, jamais publiée. Package `be.elbejjati.camera.diagnostic`, minSdk 36.
- `app/` arrivera avec M1.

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
- Une façon de mesurer qui change augmente la `revision` du test : l'app mise à jour ne redemande que ces réponses-là.
- Déroulement et lecture d'un rapport : `docs/M0-DIAGNOSTIC.md`.
- `Bench` change un seul réglage à la fois et revient à la normale après chaque essai. Un effet n'est retenu que s'il
  dépasse les variations naturelles de la scène et se répète au second essai.
- Une réponse du téléphone ne suffit pas : les expositions sont vérifiées sur les pixels, les poses longues au chronomètre.

## Tests et CI

- `build.yml`, à chaque push : lint, tests JVM, couverture, SonarQube (serveur jetable, sans jeton), APK, puis test
  end-to-end sur un émulateur Android 16, et essai de l'APK livré. Sur `main` : release.
- `security.yml` : secrets (gitleaks) et vulnérabilités des dépendances (OSV), sur `main` et chaque lundi.
- `camera/` et `probes/` sont exclus de la couverture JVM : le test end-to-end les exécute sur de vraies sessions caméra.
- L'espace de Claude n'a pas accès aux dépôts Maven : la compilation complète se fait dans la CI.
