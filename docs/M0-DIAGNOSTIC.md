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
| `fullzoom.<id>` | La session de l'app sur la caméra combinée : un zoom continu sans images entières, puis des images entières à chaque arrêt, avec et sans temps de calme avant | M2 |
| `fullcompare.<id>` | Par objectif : le délai et le traitement des images entières selon la façon de les demander, puis la même scène en RAW. Extraits de 512 × 384, pris là où il y a du détail | M2 |
| `fullways.<id>` | Des images entières sans arrêt pendant que l'objectif change, selon l'usage que l'app annonce pour ses flux | M2 |
| `zoomcameras` | Temps sans image quand l'app ferme un objectif et ouvre le suivant | M2 |
| `zoomalone.<id>` | Zoom d'un objectif ouvert seul, avec ses images RAW | M2 |
| `zoompart.<id>`, `zoompair.<id>`, `zoomall.<id>`, `zoomsessions.<id>` | Zoom de la caméra combinée avec le RAW d'un, deux ou trois objectifs, ou une session neuve pour chacun | M2 |
| `zoomshutter.<id>` | Vitesse imposée pendant le RAW | M2 |
| `zoomraw.<id>` | Zoom de la caméra combinée avec son propre RAW. Comme les autres, il s'arrête au premier silence | M2 |
| `zoomstart.<id>` | Caméra combinée, une session neuve ouverte déjà zoomée sur l'autre objectif | M2 |
| `zoomrest.<id>` | Caméra combinée, RAW au repos pendant le changement d'objectif | M2 |
| `zoomduo.<a>.<b>` | Deux caméras ouvertes en même temps : la seconde démarre pendant que la première continue | M2 |
| `zoomduofull.<id>` | La même chose, la première gardant tous ses flux, RAW compris | M2 |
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

## Résultat

Deux passages sur le téléphone, le 28 décembre 2026, ont répondu à toutes les questions sauf aux accessoires. Les mesures
utiles au développement sont dans `XPERIA-1-VIII.md`.

La 0.3.0 ajoute les essais `zoom…` : le mode Auto peut-il zoomer sans arrêter l'image entre deux objectifs ? Réponse du 29 décembre 2026 :
pas avec la caméra combinée et son RAW, qui se tait au changement d'objectif. Chaque objectif ouvert seul marche, avec un arrêt de 0,7 s.
Réponse de la 0.3.1, le même jour : deux objectifs arrière ne s'ouvrent jamais ensemble (`zoomduo`), une session neuve déjà zoomée se tait (`zoomstart`), et avec un
RAW au repos la caméra combinée reste sur le principal (`zoomrest`). Seule la caméra combinée sans RAW change d'objectif sans s'arrêter.
Réponse de la 0.3.2, toujours le même jour : avec des images entières, la caméra combinée se fige aussi au changement d'objectif. Elles viennent sans peine au repos, sur
chaque objectif, et une nouvelle session coûte 0,3 à 0,4 s sans image.

La 0.3.3 cherche quand les demander. Elle reprend la session et les réglages de l'app à l'identique : la 0.3.2 en demandait moins, et n'avait pas vu
que la session de l'essai5 resterait muette. Chaque essai a sa propre ouverture de caméra : celui qui la fige ne prive pas des autres.
