#pragma once
#include "image.h"

namespace fusion {

/** Moyenne sur un carré de 2 × [reach] + 1 pixels. Le temps de calcul ne dépend presque pas de sa taille. */
void blur(const Plane<float>& in, Plane<float>& out, int reach, const Crew& crew);

/** Réduit de moitié, chaque pixel étant la moyenne de quatre. */
Plane<float> half(const Plane<float>& in, const Crew& crew);

/**
 * Change la taille d'une image, en suivant une courbe entre ses pixels : un contour agrandi reste net.
 *
 * @param across pixels de [in] pour un pixel du résultat, en largeur. @param down la même chose en hauteur.
 */
Plane<float> resize(const Plane<float>& in, int width, int height, float across, float down, const Crew& crew);

/** Écrit dans [out] la ligne [y] d'une image agrandie [scale] fois, sans ses marches. */
void enlarge(const Plane<float>& small, int scale, int y, float* out, int width);

/** Une image lissée, sous forme de deux cartes : elle vaut slope × guide + offset, et garde donc les contours du guide. */
struct Guided {
    Plane<float> slope;
    Plane<float> offset;
};

/** Lisse des images en gardant les contours d'une autre. */
class Guide {
public:
    /** @param strength variance en dessous de laquelle un détail du guide est effacé. */
    Guide(const Plane<float>& guide, int reach, float strength, const Crew& crew);

    Guided fit(const Plane<float>& image) const;

    /** Le guide lissé par lui-même. */
    Guided self() const;

private:
    const Plane<float>& guide_;
    int reach_;
    float strength_;
    const Crew& crew_;
    Plane<float> mean_, variance_;
};

}  // namespace fusion
