#pragma once
#include <array>

#include "image.h"

namespace fusion {

/** Couleur des quatre pixels du motif, ligne par ligne : 0 rouge, 1 vert, 2 bleu. */
using Mosaic = std::array<int, 4>;

/**
 * Une image que le téléphone a déjà développée, à travers une courbe de tons qu'il annonce : clarté et couleurs à part (YUV), sur 8 bits. Elle
 * se lit comme une image RAW aux couleurs déjà posées. Ses hautes lumières saturent plus tôt, et chacun de ses pixels a ses trois couleurs.
 */
struct Developed {
    const uint8_t* luma = nullptr;
    const uint8_t* blue = nullptr;
    const uint8_t* red = nullptr;
    /** Octets d'une ligne à la suivante : pour la clarté, puis pour les couleurs. */
    int stride = 0, side = 0;
    /** Octets d'une couleur à la suivante. */
    int step = 0;
    /** La courbe à l'envers : la lumière de chaque seizième de niveau. */
    const float* curve = nullptr;

    static constexpr int LEVELS = 4096;
};

/** Une image de la caméra, RAW ou déjà développée. */
struct Shot {
    const uint16_t* pixels;
    /** Pixels d'une ligne à la suivante. */
    int stride;
    /** Lumière reçue, comparée à l'image de référence : 1 pour la même pose, 0,25 pour deux EV de moins. */
    float exposure;
    /** L'image développée, quand elle ne vient pas du capteur : [pixels] est alors nul. */
    Developed ready{};

    /** Une pose courte ne sert qu'aux hautes lumières. Les autres diffèrent un peu : l'exposition automatique suit la scène. */
    bool brief() const { return exposure < .7f; }
};

/** Bruit d'une image : variance = shot × lumière + read, en part du blanc. */
struct Noise {
    float shot;
    float read;
    float at(float light) const { return shot * std::max(light, 0.f) + read; }
};

/** Ce qu'il faut savoir du capteur pour lire ses images. */
struct Sensor {
    int width;
    int height;
    Mosaic mosaic;
    float black;
    float white;
    /** Bruit attendu. Une base, que chaque rafale corrige. */
    Noise noise;
};

/** Carré de la distance au centre d'une image, pour les pixels d'une ligne : 1 dans un coin. */
class Away {
public:
    Away(int width, int height, int y) : middle_(static_cast<float>(width - 1) * .5f), scale_(1 / (square(static_cast<float>(width) * .5f) + square(static_cast<float>(height) * .5f))), down_(square(static_cast<float>(y) - static_cast<float>(height - 1) * .5f)) {}
    float at(int x) const { return (square(static_cast<float>(x) - middle_) + down_) * scale_; }

private:
    float middle_, scale_, down_;
};

/**
 * Le vrai bruit, mesuré sur la rafale. Le téléphone éclaircit les coins de l'image pour corriger l'objectif, et le bruit monte
 * avec eux.
 */
struct Grain {
    static constexpr int RINGS = 6;
    Noise noise;
    /** Hausse du bruit, du centre aux coins. */
    std::array<float, RINGS> rise{1, 1, 1, 1, 1, 1};

    /** @param away carré de la distance au centre : 1 dans un coin. */
    float at(float away) const {
        const float ring = std::clamp(away * RINGS - .5f, 0.f, RINGS - 1.f);
        const int i = std::min(static_cast<int>(ring), RINGS - 2);
        return rise[i] + (rise[i + 1] - rise[i]) * (ring - static_cast<float>(i));
    }

    /** La hausse pour toute la ligne [y] d'une image. Elle varie doucement : une valeur pour seize pixels suffit. */
    void line(int width, int height, int y, float* out) const {
        constexpr int SAME = 16;
        const Away away(width, height, y);
        for (int x = 0; x < width; x += SAME) std::fill_n(out + x, std::min(SAME, width - x), at(away.at(x + SAME / 2)));
    }
};

/** Déplacement de chaque carreau vers sa place dans une autre image, en carrés du motif (deux pixels du capteur). */
struct Motion {
    int columns = 0;
    int rows = 0;
    std::vector<std::array<float, 2>> shifts;

    static constexpr int TILE = 16;
    const std::array<float, 2>& at(int column, int row) const {
        return shifts[static_cast<size_t>(std::min(row, rows - 1)) * columns + std::min(column, columns - 1)];
    }
};

/** Image en gris et ses réductions, pour retrouver un déplacement du plus gros au plus fin. */
class Pyramid {
public:
    Pyramid(const Shot& shot, const Sensor& sensor, const Crew& crew);

    static constexpr int LEVELS = 4;
    const Plane<uint16_t>& level(int i) const { return levels_[i]; }

    /** Netteté : la plus haute désigne l'image de référence. */
    double sharpness() const;

private:
    std::array<Plane<uint16_t>, LEVELS> levels_;
};

Motion align(const Pyramid& reference, const Pyramid& other, const Crew& crew);

/** Mesure le bruit entre une image et la référence, là où rien ne bouge. */
Grain measure(const Shot& reference, const Shot& other, const Motion& motion, const Sensor& sensor);

/**
 * Assemble une rafale sur son image de référence. Une image de plus réduit le bruit là où elle montre la même chose, et ne
 * compte pas là où le sujet a bougé. Les poses courtes remplacent ce que la référence a saturé : elles viennent en dernier, de
 * la plus longue à la plus courte.
 */
class Merger {
public:
    Merger(const Shot& reference, const Sensor& sensor, const Crew& crew);

    void add(const Shot& shot, const Motion& motion);

    /**
     * L'image assemblée, toujours avec son motif de couleurs. Le blanc de la référence vaut 1 ; le ciel peut le dépasser.
     *
     * @param gains gain de chaque couleur pour qu'un gris soit gris.
     */
    Plane<float> finish(const std::array<float, 3>& gains);

    /** Nombre d'images qui ont compté pour chaque carré du motif : le bruit qui reste en dépend. Valable après [finish]. */
    const Plane<float>& weight() const { return weight_; }

    /** Bruit d'une seule image de cette rafale. */
    const Grain& grain() const { return grain_; }

private:
    Shot reference_;
    Sensor sensor_;
    const Crew& crew_;
    Plane<float> sum_;
    Plane<float> weight_;
    Grain grain_;
    bool measured_ = false, brief_ = false;
};

}  // namespace fusion
