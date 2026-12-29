# M2, Auto de jour

L'app fait elle-même ses photos, à partir d'images RAW. Le téléphone garde le relais : si le moteur ne peut pas (mémoire pleine,
panne), sa photo JPEG le remplace. Le viseur s'arrête alors un instant, le temps de changer de session.

## Le chemin d'une photo

1. **Avant l'appui.** La session du mode Auto a trois flux : viseur, analyse et RAW. Le viseur remplit une mémoire de huit images RAW
   (`Ring`). `Watchman` mesure le contraste et le mouvement :
   un sujet rapide fait raccourcir la pose, par la priorité à la vitesse.
2. **L'appui.** L'app garde les images déjà prises : cinq à 100 ISO ou moins, huit au-delà. Une scène contrastée ajoute trois poses
   courtes, à −2,2, −2,2 et −4,6 EV (`AutoPlan`). La photo date donc de l'appui.
3. **L'assemblage** (`Fusion.assemble`, C++). La plus nette des trois dernières images sert de référence. Les autres s'alignent sur
   elle, carreau par carreau, puis comptent selon leur ressemblance : un sujet qui bouge ne laisse pas de trace, et une image
   décalée de moins d'un pixel n'adoucit pas les matières. Les poses courtes remplacent ce qui sature.
4. **Le développement** (`Negative.develop`, C++). Couleurs, bruit, tons, netteté, puis JPEG avec ses informations.

Au flash, la photo est une seule image RAW, prise pendant l'éclair. Elle suit la clarté que le téléphone donne à cette même image
dans le flux d'analyse, et ses ombres ne remontent pas : ce qui est tout près deviendrait trop clair.

Les deux dernières étapes ont chacune leur fil (`Darkroom`) : les images retournent vite à la caméra, et les photos suivantes
attendent sans bloquer le déclencheur.

## Le zoom

Une caméra combinée à qui l'on demande du RAW ne change plus d'objectif. L'app ouvre donc elle-même celui qu'il faut, chacun par sa
propre caméra (`CameraInfo.parts`). En changer arrête l'image pendant 0,7 s :

- Une focale touchée ouvre tout de suite l'objectif qui la donne, et le mouvement du zoom dure le temps qu'il arrive (0,6 s). Pendant que
  le zoom suit un doigt, celui qui est en place recadre, et le bon prend la place quand le doigt s'arrête (0,3 s). Il n'attend pas quand l'objectif en place ne peut pas montrer ce cadrage.
- La dernière image reste à l'écran, grandit ou rapetisse avec le zoom, puis s'efface sur la suivante (`Still`). Après trois secondes, ou
  en cas de panne, elle s'en va : une image figée ferait croire que tout marche.
- Une photo demandée pendant ce temps vient du nouvel objectif. Une rafale garde le sien jusqu'au bout.
- La macro automatique ouvre l'ultra grand-angle, au même cadrage.

Tout cela se décide dans `ScreenState.zoomed`. Un téléphone qui ne montre que sa caméra combinée garde le zoom d'avant.

## Si la caméra ne suit pas

- `Pulse` compte les images de chaque session. Sans première image en quatre secondes, ou après une seconde et demie de silence une fois
  lancée, la session est dite en panne. Une caméra lente a droit à plus : 45 fois l'intervalle entre deux de ses images.
- `Trials` note chaque demande risquée avant de la faire : une session, une vitesse imposée, des poses courtes, un flash en RAW. Quand une
  session qui marchait tombe, ce qu'elle essayait de nouveau est suspect avant elle : elle reprend sans. Une demande qui échoue sans avoir
  jamais marché n'est plus essayée, jusqu'à la mise à jour suivante de l'app ou du téléphone. Une session qui se fige deux fois depuis le
  démarrage du téléphone attend le suivant.
- Quand `AUTO` reste muette, l'app va droit à `PHOTO`, la plus simple : sur le Xperia, `READY` est restée muette aussi.
- Après trois secondes sans image, l'écran le dit.
- Réglages > Journal de la caméra > Partager envoie tout ce que la caméra a répondu, avec les durées. C'est la première chose à
  demander quand quelque chose ne va pas sur le téléphone.

## Choix

- **Le bruit est mesuré, pas supposé.** Le modèle de bruit du Xperia est une valeur par défaut. Chaque rafale mesure le sien, du
  centre aux coins.
- **La photo a le cadrage du viseur.** Le Xperia recadre et redresse le viseur, sans dire comment, et laisse ses RAW bruts.
  `Surveyor` compare de temps en temps les deux images pour le retrouver.
- **Elle a aussi sa clarté.** Le milieu de l'image est aussi clair que dans le viseur : la photo ressemble à ce qu'on a vu, et suit
  la correction d'exposition. En HDR Auto, une scène sombre remonte de la moitié de ce qui lui manque.
- **Les couleurs viennent du capteur.** La matrice que le Xperia joint à chaque image est trop douce. `Palette` la mélange à
  moitié avec celles qu'il annonce pour deux lumières de référence.
- **Une lampe garde sa couleur.** Une couleur saturée est déduite des deux autres. Seul ce qui sature en entier devient blanc.

## Comparer

- `scripts/compare_hdrplus.py` développe des rafales RAW que Google a publiées en 2017, à côté de son propre résultat. Dans la CI :
  `gh workflow run hdrplus.yml --ref <branche> -f bursts=10`. Les images sont dans le journal, sous licence CC BY-SA 4.0.
- `develop_burst` développe une rafale décrite par un fichier texte, sur un ordinateur.
- Le commentaire EXIF d'une photo Auto dit comment elle a été faite : images, bruit, cadre, clarté, durées, couleurs annoncées.
  `exiftool -UserComment photo.jpg`

## Essais sur le téléphone

La 0.2.0-essai1 n'affichait aucune image sur le Xperia (29 décembre 2026). La 0.2.0-essai2 revient aux trois flux garantis : l'image arrive
en 0,5 s, le RAW suit à 30 images par seconde, et une photo en selfie prend 0,7 s de l'appui au JPEG. Elle s'est figée dix secondes en
zoomant à 200 mm, puis a continué sans le mode Auto. La 0.2.0-essai3 ouvre les objectifs un par un.

| Essai | Ce qui doit se passer |
| --- | --- |
| Toucher 16, 24, 70, 200 (0.2.0-essai3) | Entre deux objectifs, l'image reste figée moins d'une seconde, puis la nouvelle arrive au bon cadrage |
| Zoomer lentement à deux doigts, de bout en bout (0.2.0-essai3) | L'objectif change quand les doigts s'arrêtent |
| Approcher un objet à moins de 10 cm, puis reculer (0.2.0-essai3) | La macro prend le relais une fois, et s'en va une fois |
| Une photo au flash | Un seul éclair pour la photo, des couleurs normales |
| La même scène avec l'app et avec l'app d'origine | Même cadrage et même clarté que le viseur, plus de détail dans l'ombre et dans le ciel |
| Contre-jour, fenêtre dans une pièce | Le ciel garde sa couleur, la pièce reste lisible |
| Un enfant ou un animal qui court | Net, et sans double contour |
| Chaque objectif, et des zooms entre deux | Le cadrage de la photo est celui du viseur |
| Dix photos d'affilée | Le déclencheur suit ; toutes arrivent dans la galerie |
| Cinq minutes de viseur | Le téléphone chauffe-t-il ? |
