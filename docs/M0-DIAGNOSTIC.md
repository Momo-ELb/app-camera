# M0, Diagnostic

## Déroulement

1. Les gestes d'abord (touche photo, lancement, visage, accessoires) : l'utilisateur a encore le téléphone en main.
2. Le téléphone posé, les tests automatiques s'enchaînent. Les plus risqués passent en dernier : 48 MP, poses au-delà de la
   limite, ralenti.
3. Le rapport.

Après une mise à jour de l'app, les réponses encore valables sont gardées et seules les autres questions sont reposées. Pour
faire redemander une réponse, augmenter la `revision` du test (`Probe`) ou du geste (`HandStep`).

Si un test bloque la caméra, le diagnostic s'arrête : continuer donnerait une série de fausses réponses. Un redémarrage du
téléphone la libère.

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
| `video…<id>` | Deux secondes vraiment encodées, viseur ouvert : 24 à 60 fps, HLG | M5 |
| `highspeed.<id>` | Ralenti à 120 fps en Full HD puis en 4K, et à 240 fps si une caméra l'annonce | M6 |
| `vendor.<id>` | Les commandes privées que le téléphone annonce, une par une | M1 à M8 |
| `vendorphoto.<id>`, `vendorvideo.<id>` | Traitement photo et vidéo du téléphone, comparé à des prises ordinaires faites avant, entre et après ; LUT du viseur | M2, M5, M7 |
| `night.<id>` | Mode nuit du téléphone par la voie officielle d'Android (CameraExtensionSession), et son délai | M3 |
| `zoom` | Objectif réellement utilisé à chaque zoom | M1 |
| `microphones` | Micros et directions que l'app peut choisir, stéréo | M5 |
| `fullres.<id>` | 48 MP en JPEG puis en RAW, avec trois secondes d'attente pour voir si la caméra survit | M3 |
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

## Ce que le Xperia 1 VIII a appris au diagnostic

Constaté sur un XQ-GE74 sous Android 17, au premier passage :

- La cadence est une clé de session. Demander 120 fps après l'ouverture fige le pilote, et la caméra reste bloquée pour
  toutes les apps. Elle est donc donnée dans les paramètres de la session, comme toute clé de `availableSessionKeys`.
- La tone curve et la white balance manuelles restent en place quand on cesse de les demander. Chaque essai a donc sa propre
  session (`RenderProbes.isolated`).
- Le modèle « photo » (TEMPLATE_STILL_CAPTURE) rend d'abord une image déjà en mémoire : un bracketing se fait avec le modèle
  du viseur.
- Les JPEG du téléphone sortent à 6 par seconde, le YUV pleine taille à 30.
- Le RAW arrive déjà débarrassé de son niveau de noir, sur 10 bits. Le modèle de bruit et la carte d'ombrage annoncés sont
  des valeurs par défaut : il faudra les mesurer.
