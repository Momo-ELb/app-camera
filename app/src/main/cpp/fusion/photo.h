#pragma once
#include "develop.h"

namespace fusion {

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

}  // namespace fusion
