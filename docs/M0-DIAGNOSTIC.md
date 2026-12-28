# M0, Diagnostic

## Ce que chaque test mesure

| Test | Mesure | Sert à |
| --- | --- | --- |
| `device` | Modèle, version, capteurs, écran, encodeurs, son du déclencheur imposé, Google Lens, endurance mode | Tous |
| `cameras` | Tout ce qu'Android et le fabricant annoncent pour chaque caméra | Tous |
| `open.<id>` | Ouverture, délai de la première image, une photo réduite | M1 |
| `raw.<id>` | Cadence du RAW pendant le viseur, puis avec dix images gardées en mémoire ; bruit | M2 |
| `manual.<id>` | Poses de 1/8000 s à la limite, ISO extrêmes, distance de mise au point, vitesse de l'autofocus | M3, M4 |
| `bracket.<id>` | Trois expositions en rafale, comparées sur les pixels ; quinze RAW d'affilée | M2 |
| `burst.<id>` | Rafale de 24 JPEG, puis YUV pleine taille | M1 |
| `render.<id>` | Bruit, netteté, tone curve, Kelvin, gains, anti-flicker, priorité ISO et vitesse | M4 |
| `torch.<id>` | Lumière reçue à trois puissances de lampe | M1 |
| `formats.<id>` | Ultra HDR (contenu de la gain map), HEIF, DNG | M3, M4 |
| `stabilization.<id>`, `correction.<id>` | Niveaux acceptés, et effet sur l'image | M5, M7 |
| `video…<id>` | Deux secondes vraiment encodées, viseur ouvert : 24 à 120 fps, HLG | M5, M6 |
| `vendor.<id>` | Les commandes privées que le téléphone annonce, une par une | M1 à M8 |
| `vendorphoto.<id>`, `vendorvideo.<id>` | Traitement photo et vidéo du téléphone, comparé à des prises ordinaires faites avant, entre et après ; LUT du viseur | M2, M5, M7 |
| `zoom` | Objectif réellement utilisé à chaque zoom | M1 |
| `microphones` | Micros et directions que l'app peut choisir, stéréo | M5 |
| `fullres.<id>` | 48 MP, puis trois secondes d'attente pour voir si la caméra survit | M3 |
| `beyond.<id>` | Poses plus longues que la limite, par les commandes privées puis par Android | M4 |

## Lire un rapport

`rapport.json` contient les réponses (`findings`) puis les mesures brutes (`records`). `resume.txt` en donne l'essentiel.
`mesures/` contient les photos réduites, des carrés RAW de 512 × 512 pixels (16 bits, petit-boutiste) et les deux photos
comparées du test `vendorphoto`.

Seuils des réponses : `model/Verdicts.kt`. Un « effect » n'est noté que s'il s'est produit deux fois de suite, dans le même
sens, et s'il dépasse les variations naturelles de la scène.

`python3 scripts/print_report.py <rapport.zip>` affiche les réponses et toutes les mesures ; avec un nom de test en plus
(`raw`, `vendor.2`), seulement celles de ce test.

## Ce que l'émulateur vérifie, et ce qu'il ne peut pas vérifier

La CI lance le vrai diagnostic sur Android 16, du premier test au partage du rapport, puis essaie l'APK livré. Un petit
enregistrement passe aussi par la caméra et l'encodeur (`VideoPathTest`), car l'émulateur n'encode pas la 4K. Les
commandes privées, la session à 120 fps, le HLG et les 48 MP n'existent que sur le téléphone.
