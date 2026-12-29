#pragma once
#include "develop.h"
#include "frame.h"

namespace fusion {

/**
 * Ce que la photo garde du viseur.
 *
 * @param width demi-largeur gardée, en demi-diagonales : 0,8 pour toute une image 4:3. @param height sa demi-hauteur : 0,6.
 */
struct View {
    Frame frame;
    float width = .8f, height = .6f;
};

/**
 * Assemble une rafale. Les images arrivent dans l'ordre où elles ont été prises, chacune avec sa propre exposition.
 *
 * @param prefer pour chaque image, sa chance de servir de référence : 0 pour jamais, 1 pour l'instant même de l'appui. Entre deux
 * images aussi bien placées, la plus nette l'emporte.
 */
Negative assemble(const std::vector<Shot>& shots, const std::vector<float>& prefer, const Sensor& sensor, const Light& light, const Crew& crew);

/**
 * Tire une photo d'une rafale assemblée.
 *
 * @param width largeur de la photo : plus grande que [crop] au zoom, plus petite pour un aperçu.
 * @param out pixels RGBA. @param stride octets d'une ligne à la suivante.
 */
void develop(const Negative& negative, const Light& light, const Style& style, const Crop& crop, uint8_t* out, int width, int height, int stride, const Crew& crew);

/** La même chose, en suivant ce que montrait le viseur : les lignes que l'objectif courbe redeviennent droites. */
void develop(const Negative& negative, const Light& light, const Style& style, const View& view, uint8_t* out, int width, int height, int stride, const Crew& crew);

}  // namespace fusion
