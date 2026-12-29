# M2, Auto de jour

L'app fait elle-même ses photos, à partir des dernières images de la caméra. Le téléphone garde le relais : si le moteur ne peut pas
(mémoire pleine, panne), sa photo JPEG le remplace. Le viseur s'arrête alors un instant, le temps de changer de session.

## Images entières ou RAW

| | Images entières (`Layout.FULL`) | RAW (`Layout.AUTO`) |
| --- | --- | --- |
| Quand | La caméra arrière, qui combine les trois objectifs | Le selfie, et un objectif imposé |
| Ce que c'est | Des images YUV de 12 MP, développées par le téléphone | Ce que le capteur a reçu |
| En mémoire avant l'appui | Non : l'app ne les demande que le temps d'une photo | Oui, les huit dernières |
| Changer d'objectif | Sans arrêter l'image, sauf si une image entière est en route : la caméra se fige | Impossible : une caméra combinée à qui l'on demande du RAW se tait ou reste sur le principal |
| Couleurs, ombrage, cadrage | Déjà faits par le téléphone, comme dans le viseur | Faits par l'app |

L'app ne touche pas aux traitements du téléphone, viseur compris : leur en imposer d'autres a rendu la session muette (essai5). Le Xperia
annonce avec chaque image la courbe de tons qu'il lui a donnée, et c'est bien la seule. L'app la défait (`ToneCurve`) et retrouve la
lumière reçue : le moteur assemble et développe ces images comme des RAW (`Reader` et `Developed`, en C++). Sur des scènes calculées, huit
images entières valent presque huit RAW, sauf au bord des couleurs vives : le téléphone n'y garde qu'un point de couleur sur quatre. Le
diagnostic 0.3.3 le mesure sur le téléphone : `fullcompare`.

### Demandées au bon moment

La session est celle de la 0.1.2, qui zoomait sans s'arrêter : viseur, analyse, photo du téléphone et images entières. Ces dernières y sont
prévues, mais personne ne les demande tant qu'il n'y a pas de photo à faire (`Supply`, `LensGate`). `SupplyTest` le vérifie face à une
caméra imaginaire qui se fige comme celle du Xperia.

- **Un doigt sur le déclencheur les fait venir**, comme la mi-course de la touche photo et la dernière seconde du retardateur (`Controls.near`).
  L'appui se compte quand le doigt se lève : les premières images sont souvent déjà là. Sinon, elles arrivent un à deux dixièmes de
  seconde plus tard, et c'est à la première que l'écran cligne.
- **Jamais pendant un zoom.** Il faut huit images du même objectif, demandées depuis le dernier changement de zoom. Un appui en plein zoom attend
  donc une demi-seconde.
- **Le zoom attend la dernière.** Tant qu'une image entière est en route, il s'arrête au bord de l'objectif en place, puis passe. Une photo garde
  le cadrage de l'appui.

## Le chemin d'une photo

1. **Avant l'appui.** `Watchman` mesure le contraste et le mouvement : un sujet rapide fait raccourcir la pose, par la priorité à la vitesse. En
   RAW, la session garde les huit dernières images en mémoire (`Ring`).
2. **L'appui.** L'app réunit cinq images à 100 ISO ou moins, huit au-delà : celles qui sont en mémoire, ou les prochaines. Une scène
   contrastée ajoute trois poses courtes, à −2,2, −2,2 et −4,6 EV (`AutoPlan`). Une caméra qui vient de s'ouvrir règle d'abord sa
   lumière, et un focus qui cherche encore a droit à une demi-seconde : l'app attend quatre images nettes plutôt que d'en développer
   une seule, pleine de bruit (`Moment`).
3. **L'assemblage** (`Fusion.assemble`, C++). La plus nette des trois images les plus proches de l'appui sert de référence. Les autres s'alignent sur
   elle, carreau par carreau, puis comptent selon leur ressemblance : un sujet qui bouge ne laisse pas de trace, et une image
   décalée de moins d'un pixel n'adoucit pas les matières. Les poses courtes remplacent ce qui sature.
4. **Le développement** (`Negative.develop`, C++). Couleurs, bruit, tons, netteté, puis JPEG avec ses informations.

Au flash, la photo est une seule image, prise pendant l'éclair. Elle suit la clarté que le téléphone donne à cette même image
dans le flux d'analyse, et ses ombres ne remontent pas : ce qui est tout près deviendrait trop clair.

Les deux dernières étapes ont chacune leur fil (`Darkroom`) : les images retournent vite à la caméra, et les photos suivantes
attendent sans bloquer le déclencheur. Chaque étape se dit à l'écran (`Step`) : la photo est prise, une image seule est prête à être
montrée, tant d'images sont assemblées.

## Ce que l'app fait d'elle-même

Une pastille sur l'image l'annonce : HDR quand la scène est contrastée, Mouvement avec la vitesse choisie quand le sujet bouge. Un
toucher la refuse. Le refus vaut pour cette scène : trois secondes après qu'elle a changé, il s'oublie. Le HDR et le rendu habituels
sont dans les réglages.

Les poses courtes se prennent même quand le HDR est coupé : il peut ainsi se remettre après coup.

## La photo ouverte

La vignette ouvre la dernière photo à la place du viseur, même si elle n'est pas finie (`ReviewHandler`, `ui/review/`).

- **Tout de suite, une image seule**, sans traitement. Puis la réglette compte les images assemblées, et la photo prend sa place. Le cadre de la
  vignette se remplit pendant ce temps, avec le nombre de photos en attente quand il y en a plusieurs.
- **Le HDR et le rendu se changent après coup.** L'app garde la rafale assemblée des vingt dernières photos (`RollStore`) : six à neuf
  mégaoctets chacune, dans le cache. Android peut le vider quand la place manque ; la réglette le dit alors, et la photo reste telle quelle. Un
  aperçu répond d'abord ; la photo est refaite en entier 0,6 s après le dernier changement, à la même place dans la galerie, avec les
  mêmes informations.
- **Avant** montre l'image seule. Un doigt posé sur la photo aussi, le temps qu'il y reste.
- **Supprimer** met la photo dans la corbeille de la galerie, et Annuler l'en sort.
- Un glissement vers la gauche montre la photo d'avant. Le déclencheur, la touche photo, le retour et « Photo » ramènent au viseur.
- Téléphone verrouillé, seules les photos prises depuis qu'il l'est se voient.

La rafale gardée (`fusion/roll.h`) est arrondie bien en dessous de son bruit, puis codée par différences. Sur les scènes de test, la photo
refaite s'écarte de l'originale de 0,1 niveau sur 255 en moyenne, et de 2 au plus.

## Quand on quitte l'app

- Les photos en route vont au bout. Un court service (`FinishingService`) demande à Android de ne pas arrêter l'app. Sa notification ne se
  montre qu'au-delà de dix secondes, et seulement si l'utilisateur a autorisé celles de l'app ; elle ne le lui demande pas.
- Un téléphone très chaud (`THERMAL_STATUS_SEVERE`) assemble quatre images au lieu de huit, et le dit.

## Le zoom

La caméra combinée passe d'un objectif à l'autre sans arrêter l'image, comme dans l'app d'origine.

- **Chaque focale gravée tombe sur son objectif.** Le Xperia ne prend son téléobjectif de 70 mm qu'à ×3, alors que 70 mm font ×2,92 :
  `CameraInfo.zoomFor` relie donc les focales gravées aux zooms où la caméra change d'objectif (`Lens.from`).
- **La session part toujours de ×1**, puis rejoint le zoom voulu avant de se montrer (`Camera2Engine.approach`) : ouverte directement à ×8,3, la même est
  restée vide.
- **La macro automatique est un zoom juste sous ×1** : le principal ne couvre plus ce champ, la caméra prend l'ultra grand-angle. Elle part
  quand le principal arrive au bout de son focus (10 cm), ou presque et sans être net (`MacroWatch`).
- Une photo n'assemble que des images du même objectif et du même zoom.

### Quand la caméra combinée ne suit pas

Si elle refuse les images entières, ou se fige malgré ces précautions, l'app ouvre elle-même l'objectif qu'il faut, chacun par sa propre caméra et
avec son RAW (`CameraCatalog.apart`, `CameraInfo.parts`). En changer arrête alors l'image pendant 0,7 s :

- Une focale touchée ouvre tout de suite l'objectif qui la donne, et le mouvement du zoom dure le temps qu'il arrive (0,6 s). Pendant que
  le zoom suit un doigt, celui qui est en place recadre, et le bon prend la place quand le doigt s'arrête (0,3 s). Il n'attend pas quand l'objectif en place ne peut pas montrer ce cadrage.
- La dernière image reste à l'écran, grandit ou rapetisse avec le zoom, puis s'efface sur la suivante (`Still`). Après trois secondes, ou
  en cas de panne, elle s'en va : une image figée ferait croire que tout marche.
- Une photo demandée pendant ce temps vient du nouvel objectif. Une rafale garde le sien jusqu'au bout.
- La macro automatique ouvre l'ultra grand-angle, au même cadrage, entre ×1 et ×2.

Tout cela se décide dans `ScreenState.zoomed`.

## Si la caméra ne suit pas

- `Pulse` compte les images de chaque session. Sans première image en deux secondes et demie, ou après une seconde et demie de silence une fois
  lancée, la session est dite en panne. Une caméra lente a droit à plus : 45 fois l'intervalle entre deux de ses images.
- `Trials` note chaque demande risquée avant de la faire : une session, une vitesse imposée, des poses courtes, un flash en RAW. Quand une
  session qui marchait tombe, ce qu'elle essayait de nouveau est suspect avant elle : elle reprend sans. Une demande faite une seule fois
  n'est plus suspecte après dix secondes. Une demande qui échoue sans avoir
  jamais marché n'est plus essayée, jusqu'à la mise à jour suivante de l'app ou du téléphone. Une session qui se fige deux fois depuis le
  démarrage du téléphone attend le suivant.
- Quand `FULL` tombe sur la caméra combinée, l'app ouvre ses objectifs un par un. Quand `AUTO` reste muette, elle va droit à `PHOTO`, la plus
  simple.
- Les images entières ne sont dites bonnes qu'après avoir changé d'objectif : c'est là que la caméra se fige.
- Après trois secondes sans image, l'écran le dit.
- Réglages > Journal de la caméra > Partager envoie tout ce que la caméra a répondu, avec les durées. C'est la première chose à
  demander quand quelque chose ne va pas sur le téléphone.

## Choix

- **Le bruit est mesuré, pas supposé.** Le modèle de bruit du Xperia est une valeur par défaut. Chaque rafale mesure le sien, du
  centre aux coins.
- **La photo a le cadrage du viseur.** Les images entières l'ont déjà. Pour le RAW, le Xperia recadre et redresse le viseur sans dire comment :
  `Surveyor` compare de temps en temps les deux images pour le retrouver.
- **Elle a aussi sa clarté.** Le milieu de l'image est aussi clair que dans le viseur : la photo ressemble à ce qu'on a vu, et suit
  la correction d'exposition. En HDR Auto, une scène sombre remonte de la moitié de ce qui lui manque.
- **Les couleurs d'un RAW viennent du capteur.** La matrice que le Xperia joint à chaque image est trop douce. `Palette` la mélange à
  moitié avec celles qu'il annonce pour deux lumières de référence. Une image entière garde celles du téléphone, qui sont aussi celles du viseur.
- **Une lampe garde sa couleur.** Une couleur saturée est déduite des deux autres. Seul ce qui sature en entier devient blanc.

## Comparer

- `scripts/compare_hdrplus.py` développe des rafales RAW que Google a publiées en 2017, à côté de son propre résultat. Dans la CI :
  `gh workflow run hdrplus.yml --ref <branche> -f bursts=10`. Les images sont dans le journal, sous licence CC BY-SA 4.0.
- `develop_burst` développe une rafale décrite par un fichier texte, sur un ordinateur.
- Le commentaire EXIF d'une photo Auto dit comment elle a été faite : images, bruit, cadre, clarté, durées, couleurs annoncées.
  `exiftool -UserComment photo.jpg`

## Essais sur le téléphone

- **0.2.0-essai1** (29 décembre 2026) : aucune image, cinq flux étaient de trop.
- **0.2.0-essai2** : l'image arrive en 0,5 s, le RAW suit à 30 images par seconde. Elle s'est figée en zoomant à 200 mm.
- **0.2.0-essai3** : les objectifs s'ouvrent un par un, avec un arrêt de 0,7 s. La macro ne partait pas, et certaines photos n'avaient
  qu'une image.
- **0.2.0-essai4** : corrige les deux. L'arrêt entre deux objectifs gêne, au zoom comme en macro.
- **0.2.0-essai5** : la caméra combinée revient, avec des images entières sans traitement à la place du RAW. Elle n'a donné aucune image : l'app est
  revenue seule aux objectifs un par un, et à leur arrêt. Les photos s'ouvrent dans l'app.
- **0.2.0-essai6** : la session de la 0.1.2, et des images entières demandées seulement pour une photo.

| Essai | Ce qui doit se passer |
| --- | --- |
| Glisser la réglette d'un bout à l'autre, et retour | L'image suit sans s'arrêter, changements d'objectif compris |
| Toucher 70, puis 16 | L'image y va d'un mouvement ; la photo à 70 mm vient du téléobjectif (nom de l'objectif sur la réglette) |
| Photographier à 24, 70 puis 16 mm, et zoomer aussitôt après chaque photo | L'image continue ; le journal dit « images entières à la demande : marche » |
| Quitter l'app à 140 mm, puis y revenir | L'image revient à 140 mm |
| Approcher un objet à moins de 10 cm, puis reculer | La macro prend le relais une fois, et s'en va une fois, sans arrêt |
| Une fenêtre dans une pièce sombre | La pastille HDR s'affiche ; le ciel garde sa couleur, la pièce reste lisible |
| Toucher la pastille, puis photographier | Le ciel est blanc ; remettre le HDR sur la photo le retrouve |
| Un enfant ou un animal qui court | La pastille Mouvement donne la vitesse ; la photo est nette, sans double contour |
| Cinq photos d'affilée, puis la vignette | Le déclencheur suit ; la vignette compte, et chaque photo se finit à l'écran |
| Changer le rendu, puis ouvrir la galerie | La photo y a changé, à la même place |
| Supprimer, puis Annuler | La photo revient |
| Photographier et quitter aussitôt | La photo est dans la galerie |
| Une photo au flash | Un seul éclair pour la photo, des couleurs normales |
| La même scène avec l'app et avec l'app d'origine | Même cadrage et même clarté que le viseur, plus de détail dans l'ombre et dans le ciel |
| Chaque objectif, et des zooms entre deux | Le cadrage de la photo est celui du viseur |
| Cinq minutes de viseur | Le téléphone chauffe-t-il ? |
