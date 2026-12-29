# Ce que la caméra du Xperia 1 VIII fait vraiment

Mesuré par le diagnostic (0.1.0 à 0.3.2) et par le journal de l'app sur un XQ-GE74 sous Android 17, les 28 et 29 décembre 2026. À lire
avant d'écrire du code caméra : plusieurs demandes acceptées ailleurs bloquent ce téléphone.

## Caméras

| Id | Rôle | Équivalent | Pose | ISO | Focus | Première image |
| --- | --- | --- | --- | --- | --- | --- |
| 0 | Les trois objectifs arrière combinés, niveau FULL | zoom 0,697 à 17,99 | celle de l'objectif actif | | | 570 ms |
| 1 | Selfie | | 1/8000 s à 1/4 s | 64 à 3200 | fixe | 390 ms |
| 2 | Principal | 24 mm, f/1.9 | 1/8000 s à 1 s | 25 à 3200 | dès 10 cm | 530 ms |
| 3 | Téléobjectif, niveau LIMITED | 70 mm, f/2.9 | 1/8000 s à 1/10 s | 50 à 3200 | dès 15 cm | 480 ms |
| 4 | Ultra grand-angle | 16 mm, f/2.0 | 1/8000 s à 1/10 s | 50 à 3200 | dès 5 cm | 470 ms |

- Correction d'exposition : de −2 à +2 EV, par pas de 1/12.
- Sur la caméra 0, l'ultra grand-angle sert sous ×1, le principal jusqu'à ×2,9 et le téléobjectif dès ×3. À 70 mm (×2,92), ce serait donc
  encore le principal, recadré : l'app demande ×3 pour sa focale gravée de 70 mm (`Lens.from`). Android donne l'objectif actif
  (`LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID`), avec un peu d'avance sur le zoom de la même réponse.
- La caméra 0 change d'objectif sans arrêter l'image, tant qu'on ne lui demande ni RAW ni images entières (YUV 4000 × 3000).
- Changer de session sans fermer la caméra 0 arrête l'image 300 à 380 ms.
- Passer d'une caméra à l'autre prend 0,65 à 0,75 s : 290 à 350 ms pour fermer et ouvrir, 7 à 30 ms pour la session, puis 320 à 400 ms
  jusqu'à la première image. `abortCaptures` avant de fermer n'y change rien. La première image RAW arrive 400 ms après l'ouverture de la session.
- Un zoom demandé se voit environ 300 ms plus tard.
- Au plus près, le focus annonce exactement 10 dioptries (principal), 6,67 (téléobjectif) et 20 (ultra grand-angle).
- L'avant et l'arrière s'ouvrent ensemble (caméras 0 et 1). C'est la seule paire qu'Android annonce, et la seule possible : deux objectifs
  arrière ensemble, ou la caméra 0 avec l'un d'eux, sont refusés (« trop de caméras ouvertes »).

## Ce qu'il ne faut jamais faire

- **Demander une pose plus longue que la plage annoncée.** À 4 s, le pilote s'arrête (`ERROR_CAMERA_DEVICE`). Au-delà de
  1 s, empiler.
- **Donner la cadence après l'ouverture de la session.** `CONTROL_AE_TARGET_FPS_RANGE` est une clé de session : la changer en
  route fige le pilote, et la caméra reste bloquée pour toutes les apps jusqu'au redémarrage. Toute clé de
  `availableSessionKeys` (cadence, zoom, ouverture, stabilisation) se donne dans les paramètres de la session. Seul le zoom
  peut changer ensuite : treize valeurs essayées dans la même session, sans blocage.
- **Demander plus de trois flux avec du RAW.** Viseur, analyse et RAW : c'est ce qu'Android garantit. La 0.2.0-essai1 en demandait
  cinq, avec le JPEG et le YUV entiers, et son viseur est resté vide, sans la moindre erreur. `isSessionConfigurationSupported` ne
  suffit donc pas : seule la première image dit qu'une session marche.
- **Changer d'objectif sur la caméra 0 pendant que le RAW tourne.** Elle devient muette, sans erreur, quelle que soit la vitesse imposée.
  Android prévoit d'ailleurs qu'une caméra combinée à qui l'on demande du RAW reste sur son objectif d'origine
  ([documentation](https://source.android.com/docs/core/camera/multi-camera)). Avec un flux RAW seulement prévu dans la session, elle reste
  sur le principal à tous les zooms, et l'image s'arrête 0,3 à 0,6 s à chaque demande. Le RAW de chaque objectif lui est refusé. Seuls, en
  revanche, tous zooment à 30 images par seconde avec leur RAW.
- **Changer d'objectif sur la caméra 0 pendant qu'une image entière est en route.** Elle se fige aussi (« Error waiting to drain »), avec les
  traitements habituels du téléphone comme sans. Au repos, en revanche, elle en donne 30 par seconde sur chaque objectif. L'app ne les
  demande donc que zoom posé (`LensGate`). Le diagnostic 0.3.3 vérifie que cela suffit.
- **Ouvrir déjà zoomée une session lourde de la caméra 0.** À ×3,5 avec du RAW, une seule image ; à ×8,3 avec le JPEG et le YUV entiers,
  aucune. Avec le seul YUV en plus du viseur et de l'analyse, elle répond en 370 à 435 ms à ×0,7, ×3,5 et ×8,3. Dans le doute, partir de ×1, puis zoomer.
- **Imposer des traitements au viseur de la caméra 0.** Une session sans flux JPEG, avec une courbe à elle, sans réduction de bruit ni netteté et le
  zoom dans ses paramètres, n'a pas donné une image (0.2.0-essai5). On ne sait pas encore laquelle de ces demandes est de trop.
- **Imposer une courbe de tons et croire qu'elle s'applique.** L'image n'est pas celle qu'on a demandée : presque droite, et plus sombre. La courbe
  que le téléphone choisit lui-même, en revanche, est bien celle qu'il annonce avec l'image (`TONEMAP_CURVE`, 32 points, la même pour les trois
  couleurs) : l'image s'en déduit à 1 % près.
- **Attendre une réponse sans limite.** Une session peut devenir muette. L'app compte les images, en change quand le silence dure, et
  s'en souvient (`Pulse`, `Trials`).
- **Compter sur un retour à la normale.** La tone curve et la white balance manuelles restent en place quand on cesse de les
  demander. Les redemander en automatique, ou rouvrir la session.
- **Faire un bracketing avec `TEMPLATE_STILL_CAPTURE`.** Ce modèle rend d'abord une image déjà en mémoire, et toute la série
  est décalée d'un cran. Avec `TEMPLATE_PREVIEW`, les poses sont exactes.
- **Se fier au modèle de bruit et à la carte d'ombrage.** Ce sont des valeurs par défaut, à mesurer nous-mêmes.
- **Développer un RAW avec la seule matrice de couleur du résultat** (`COLOR_CORRECTION_TRANSFORM`). Elle est trop douce : le
  téléphone ajoute des couleurs ensuite. Les matrices des caractéristiques (`SENSOR_FORWARD_MATRIX1` et `2`) sont les vraies. Les
  gains, eux, sont justes.

## Débits

| Flux | Mesure |
| --- | --- |
| RAW 4000 × 3000, 10 bits, noir déjà retiré (0), blanc 1023 | 30 par seconde, dix images gardées en mémoire, 60 ms de délai |
| YUV 4000 × 3000 | 30 par seconde |
| JPEG 4000 × 3000 du téléphone | 5,5 par seconde : l'app compresse elle-même ses rafales |
| JPEG et RAW 8000 × 6000 (principal) | Une photo de chaque, la caméra continue |
| De l'appui au JPEG | 350 ms, sans ZSL : partir des RAW en mémoire |
| Vidéo 4K à 24, 25, 30, 50, 60 fps ; HLG 10-bit jusqu'à 4K60 | Aucune image perdue |
| Ralenti 4K et Full HD à 120 fps (principal) | Aucune image perdue sur deux secondes |
| Ralenti Full HD à 240 fps (caméra 0) | 16 images perdues sur 475 |

## Réglages

- Répondent : ISO ou vitesse prioritaire, Kelvin de 2500 à 9900 et gains de couleur, tone curve, anti-flicker 50 et 60 Hz,
  deux niveaux de stabilisation, lampe à trois niveaux, flash à neuf.
- Noise reduction : coupée ou normale, rien entre les deux. Coupée à 3200 ISO, l'image garde environ dix fois plus de bruit.
- Netteté : les trois modes d'Android donnent la même image. Elle se règle dans notre traitement.

## Ce que le téléphone garde pour lui

- Ultra HDR (gain map vide), HEIF, correction de distorsion, stabilisation renforcée, traitement photo multi-images.
- Visages : aucun trouvé en 120 images, alors que le mode simple est annoncé. La détection est à nous.
- Le mode nuit répond par la voie officielle (`EXTENSION_NIGHT`, caméras 0 et 2) : utile comme repère en M3.
- Téléphone en veille, la touche photo ouvre l'app du fabricant ; son réglage n'en propose pas d'autre.

## Autres apps

- Google Lens est installé et répond à `google://lens`, mais se referme devant une app qui n'est pas celle du fabricant. Il
  accepte une image par `ACTION_SEND`.

## À vérifier en M1

- L'appui à fond sur la touche photo (`KEYCODE_CAMERA`) : seul le premier cran (`KEYCODE_FOCUS`) est arrivé pendant les
  deux passages du diagnostic.
- La première image avec les paramètres de session donnés dès l'ouverture.
- La tuile des réglages rapides, téléphone verrouillé.
