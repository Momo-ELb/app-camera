# M1, comptage des gestes

Le plan demande deux choses : jamais plus de gestes que dans l'app photo d'origine du téléphone, et moins au total. Vingt
tâches courantes servent de témoins.

## Règles

- Départ : app ouverte sur le viseur, mode Photo, téléphone debout, réglages d'origine.
- Un geste est un toucher, un glissement, un appui maintenu, un défilement (quelle que soit sa longueur) ou un retour.
- Arrivée : la photo est prise avec ce réglage. Pour un réglage durable, on est revenu au viseur.
- Les mêmes règles valent pour les deux apps, par le chemin le plus court.

## Résultat

| Tâche | Cette app | App d'origine |
| --- | --- | --- |
| Prendre une photo | 1 | 1 |
| Revoir la photo prise | 1 | 1 |
| Ouvrir le lien d’un QR code | 1 | 1 |
| Photographier de très près | 1 | 1 |
| Prendre une rafale | 1 | 4 |
| Photographier un sujet touché du doigt | 2 | 2 |
| Prendre un selfie | 2 | 2 |
| Prendre un selfie dans le noir | 2 | 2 |
| Photographier au téléobjectif | 2 | 2 |
| Photographier à 50 mm | 2 | 2 |
| Photographier en flash automatique | 2 | 2 |
| Photographier avec le flash | 2 | 3 |
| Photographier avec la lampe | 2 | 3 |
| Éclaircir la photo | 2 | 3 |
| Photographier avec 3 s de retardateur | 2 | 3 |
| Prendre une photo carrée | 2 | 3 |
| Afficher une grille | 3 | 6 |
| Changer le rôle des touches de volume | 4 | 7 |
| Couper les sons | 4 | 7 |
| Enregistrer sur la carte SD | 4 | 7 |
| **Total** | **42** | **62** |

## D'où viennent ces nombres

- **Cette app** : `WitnessTasksTest` fait chaque tâche au doigt sur l'app et compte. Le test échoue si une tâche demande un
  geste de plus, ou si ce tableau ne dit pas la même chose que lui.
- **App d'origine** : lus dans l'app elle-même, version 1.2.1.A.0.14, sans la faire tourner. À confirmer sur le téléphone. En
  mode Photo, une icône bascule le flash entre Off et Auto. Le format, le retardateur et les autres valeurs du flash sont
  dans un panneau, derrière le bouton de menu ; prendre la photo le referme. Le reste est dans une liste, derrière un bouton de
  ce panneau, et chaque réglage y ouvre sa propre page. La rafale n'existe qu'en mode Pro : quatre gestes au moins.

## L'exception

Google Lens demande deux gestes (« Plus », puis Google Lens), et un seul une fois épinglé à côté des modes. L'app d'origine
le garde en permanence dans le viseur, à un geste.
