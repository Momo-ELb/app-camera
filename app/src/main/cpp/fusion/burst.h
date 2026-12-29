#pragma once
#include <array>

#include "image.h"

namespace fusion {

/** Couleur des quatre pixels du motif, ligne par ligne : 0 rouge, 1 vert, 2 bleu. */
using Mosaic = std::array<int, 4>;

/** Une image RAW telle que la caméra la donne. */
struct Shot {
    const uint16_t* pixels;
    /** Pixels d'une ligne à la suivante. */
    int stride;
    /** Lumière reçue, comparée à l'image de référence : 1 pour la même pose, 0,25 pour deux EV de moins. */
    float exposure;
};

/** Ce qu'il faut savoir du capteur pour lire ses images. */
struct Sensor {
    int width;
    int height;
    Mosaic mosaic;
    float black;
    float white;
    /** Bruit attendu, en part du blanc : variance = shot × lumière + read. Une base, que chaque rafale corrige. */
    float shot;
    float read;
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

/**
 * Assemble une rafale sur son image de référence. Une image de plus réduit le bruit là où elle montre la même chose, et ne
 * compte pas là où le sujet a bougé. Les poses courtes remplacent ce que la référence a saturé.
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

    /** Bruit mesuré sur cette rafale, comparé au bruit attendu. */
    float noise() const { return noise_; }

private:
    float measure(const Shot& shot, const Motion& motion) const;

    Shot reference_;
    Sensor sensor_;
    const Crew& crew_;
    Plane<float> sum_;
    Plane<float> weight_;
    float noise_ = 0;
};

}  // namespace fusion
