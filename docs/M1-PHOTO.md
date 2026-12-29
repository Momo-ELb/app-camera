# M1, Socle et Photo

## Essais sur le téléphone

L'émulateur prend de vraies photos, mais il n'a ni les objectifs, ni la touche photo, ni les vitesses du Xperia. Mohamed a
essayé la 0.1.0 fin décembre 2026 : tout marche, sauf Google Lens, corrigé dans la 0.1.1. Les visages et les QR codes n'ont
jamais marché avant la 0.1.2 : le viseur n'envoyait aucune image à l'analyse. L'émulateur ne montre ni visage ni QR code, donc
aucun test ne le voyait ; `EngineTest` compte maintenant les images analysées.

| Essai | Ce qui doit se passer |
| --- | --- |
| Ouvrir l'app plusieurs fois | L'image arrive aussi vite que dans l'app d'origine. La durée exacte est dans logcat : `Fully drawn` |
| Touche photo, premier cran puis à fond | Le premier cran fait le focus et le verrouille ; à fond, la photo part. Gardée enfoncée, c'est une rafale |
| Glisser le déclencheur et tenir deux secondes | 10, 20 puis 30 images par seconde. Le compteur et le nombre de photos dans la galerie sont égaux |
| Approcher un petit objet du principal | Sous 10 cm environ, « Macro » s'affiche et l'image redevient nette sans changer de cadrage |
| Glisser la réglette d'un bout à l'autre | L'image suit le doigt sans s'arrêter, changements d'objectif compris (0.1.x ; depuis M2, voir `M2-AUTO.md`) |
| Zoomer à 70 mm dans une pièce sombre | L'app dit que le principal remplace le téléobjectif, et propose de l'imposer (0.1.x : l'app choisit désormais elle-même) |
| Viser un visage, puis plusieurs (0.1.2) | Un cadre suit le visage le plus proche du centre, et le focus vise les yeux |
| Viser un QR code (0.1.2) | Son contenu s'affiche en bas de l'image, avec de quoi l'ouvrir ou le copier |
| Selfie dans le noir | L'écran éclaire le visage, puis la photo part |
| Chaque format, debout et couché | La photo a le bon format et s'affiche dans le bon sens |
| Téléphone verrouillé, tuile des réglages rapides | L'app s'ouvre par-dessus l'écran verrouillé, sans montrer les photos d'avant |
| Prendre une photo et quitter aussitôt | La photo est dans la galerie |
| Google Lens (0.1.1) | L'image cligne, puis Lens s'ouvre sur ce qu'on vise. Rien ne s'ajoute à la galerie |
| Calibrer le niveau, téléphone posé sur la tranche (0.1.1) | La réponse s'affiche en bas des réglages ; l'horizon devient bleu dans cette position |

## Choix

- **Photo : le JPEG du téléphone, demandé à l'appui.** Le Xperia ne propose pas ZSL, et il lui faut 350 ms de l'appui au
  fichier. M2 partira des RAW déjà en mémoire. L'app demande quand même ZSL aux téléphones qui l'ont.
- **Rafale faite par l'app.** Le JPEG du téléphone plafonne à 5,5 images par seconde. L'app prend les images YUV entières et
  les compresse sur quatre cœurs. Une image en trop est sautée, et n'est pas comptée.
- **Visages : BlazeFace, dans l'app.** Le téléphone n'en trouve aucun. Le modèle tourne sur le processeur, sans Internet.
- **Objectif actif nommé.** Android dit lequel travaille. L'app l'affiche, et ouvre sa caméra seule quand on l'impose.
- **Flash et éclairage des selfies réglés à part.** À l'arrière, le flash est coupé d'origine. Devant, l'écran éclaire tout seul
  dans le noir.
- **La lampe ne se retient pas.** Elle s'éteint en quittant l'app.
- **Google Lens reçoit une image.** Google n'ouvre le viseur de Lens (`google://lens`) qu'aux apps photo des fabricants, et le
  referme aussitôt devant les autres. L'app prend donc ce qu'on vise et l'envoie, comme le menu « Partager ». L'image ne passe
  pas par la galerie et ne contient pas la position.
- **Le niveau se calibre sur la tranche.** À plat, le bloc des objectifs penche le téléphone : la bulle garde le zéro du
  fabricant.

## Mis de côté

- Lancer l'app par la touche photo quand elle est fermée : Android réserve ce geste à l'app d'origine. La tuile des réglages
  rapides et l'écran d'accueil le remplacent.
- Répondre à une autre app qui demande une photo : réservé aux apps préinstallées.
