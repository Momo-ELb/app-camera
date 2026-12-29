#pragma once
#include "burst.h"
#include "filters.h"

namespace fusion {

/** Rouge, vert et bleu, en trois plans. */
struct Picture {
    Plane<float> red, green, blue;
    /** Lumière la plus forte que la rafale sait mesurer en vert : au-delà, un gris devient blanc. */
    float limit = 1;
    int width() const { return green.width(); }
    int height() const { return green.height(); }
    std::array<Plane<float>*, 3> planes() { return {&red, &green, &blue}; }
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
    /**
     * Clarté du milieu de l'image dans le viseur, de 0 à 1 : la photo ressemble ainsi à ce qu'on a vu, et suit l'exposition que
     * l'utilisateur a corrigée. Négative si on ne la connaît pas.
     */
    float seen = -1;
    /** Laisser le bruit de l'image : c'est ainsi que le capteur l'a vue. */
    bool noisy = false;
};

/** Partie de l'image à garder, en pixels du capteur. Le zoom n'en garde que le milieu. */
struct Crop {
    int left, top, width, height;
};

/**
 * Une rafale assemblée, avant ses couleurs et ses tons : de quoi en tirer une photo tout de suite, ou une autre plus tard avec
 * un rendu différent. Elle garde le motif de couleurs du capteur.
 */
struct Negative {
    Mosaic mosaic{};
    /** Racine carrée de la lumière, sur 16 bits : 65535 pour [limit]. Le blanc de l'image de référence vaut 1. */
    Plane<uint16_t> roots;
    /** Nombre d'images qui ont compté pour chaque carré du motif, en seizièmes. */
    Plane<uint8_t> weight;
    Grain grain;
    float limit = 1;
    /** Rang de l'image de référence dans la rafale. */
    int reference = 0;

    int width() const { return roots.width(); }
    int height() const { return roots.height(); }
};

/**
 * Retrouve les trois couleurs de chaque pixel. Tout se passe sur la racine carrée de la lumière : le bruit y est le même
 * partout, et un contour très contrasté ne déborde pas.
 *
 * @return les racines carrées de la lumière, gris corrigé.
 */
Picture demosaic(const Negative& negative, const Light& light, const Crop& crop, const Crew& crew);

/** La même chose en plus petit et bien plus vite : un pixel pour [step] × [step] carrés du motif. */
Picture reduce(const Negative& negative, const Light& light, const Crop& crop, int step, const Crew& crew);

/** Bruit qui reste à chaque endroit de l'image, comparé à [Grain.noise] : il dépend des images qui ont compté et de la place. */
Plane<float> remains(const Negative& negative, const Crop& crop, int step, const Crew& crew);

/** Retire le bruit qui reste, surtout celui des couleurs. [rest] est à la moitié de la taille de l'image. */
void clean(Picture& picture, const Plane<float>& rest, const Noise& noise, const Crew& crew);

/**
 * Donne à l'image ses couleurs et ses tons, et l'écrit en RGBA. Elle sert de brouillon : son contenu est perdu.
 *
 * @param scale taille de l'image, comparée à celle du capteur. Agrandie, un détail y est plus large, et la netteté le suit.
 */
void render(Picture& picture, const Light& light, const Style& style, float scale, uint8_t* out, int stride, const Crew& crew);

}  // namespace fusion
