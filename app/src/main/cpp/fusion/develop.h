#pragma once
#include "burst.h"
#include "filters.h"

namespace fusion {

/** Rouge, vert et bleu, en trois plans. */
struct Picture {
    Plane<float> red, green, blue;
    /** Lumière la plus forte que la rafale sait mesurer : au-delà, tout est blanc. */
    float limit = 1;
    int width() const { return green.width(); }
    int height() const { return green.height(); }
};

/** Couleurs de la scène, données par la caméra avec chaque image. */
struct Light {
    /** Gain de chaque couleur pour qu'un gris soit gris ; celui du vert vaut 1. */
    std::array<float, 3> gains;
    /** Des couleurs du capteur au sRGB linéaire, ligne par ligne. */
    std::array<float, 9> matrix;
};

enum class Hdr { OFF, AUTO, STRONG };
enum class Look { NATURAL, CONTRASTED };

struct Style {
    Hdr hdr = Hdr::AUTO;
    Look look = Look::NATURAL;
    /** Correction demandée, en EV. */
    float exposure = 0;
};

/**
 * Retrouve les trois couleurs de chaque pixel. Tout se passe sur la racine carrée de la lumière : le bruit y est le même
 * partout, et un contour très contrasté ne déborde pas.
 *
 * @param mosaic image assemblée, dans l'échelle de la référence.
 * @param limit voir [Picture].
 * @return les racines carrées de la lumière, gris corrigé.
 */
Picture demosaic(const Plane<float>& mosaic, const Mosaic& pattern, const Light& light, float limit, const Crew& crew);

/** Bruit d'une seule image, mesuré sur la rafale : variance = shot × lumière + read. */
struct Grain {
    float shot;
    float read;
};

/** Retire le bruit qui reste, surtout celui des couleurs. [weight] dit combien d'images ont compté à chaque endroit. */
void clean(Picture& picture, const Plane<float>& weight, const Grain& grain, const Crew& crew);

/** Donne à l'image ses couleurs et ses tons, et l'écrit en RGBA. Elle sert de brouillon : son contenu est perdu. */
void render(Picture& picture, const Light& light, const Style& style, uint8_t* out, int stride, const Crew& crew);

}  // namespace fusion
