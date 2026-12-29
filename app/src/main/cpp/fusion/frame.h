#pragma once
#include "burst.h"

namespace fusion {

/**
 * Où lire, dans l'image du capteur, chaque point de ce que montre le viseur. Le téléphone recadre et redresse l'image du viseur ;
 * ses images RAW restent brutes. Les points sont comptés depuis le centre, en demi-diagonales : (0,8 ; 0,6) est un coin d'une
 * image 4:3.
 */
struct Frame {
    /** Part du champ de l'objectif que montre le viseur. */
    float scale = 1;
    float x = 0, y = 0;
    /** Courbure des lignes droites par l'objectif, qui grandit vers les bords. */
    float bend = 0, curl = 0;

    std::array<float, 2> at(float u, float v) const {
        const float a = x + scale * u, b = y + scale * v, away = a * a + b * b, k = 1 + away * (bend + curl * away);
        return {a * k, b * k};
    }

    /** Le même objectif, à un autre zoom. */
    Frame zoomed(float by) const { return {scale / by, x, y, bend, curl}; }

    /** L'image entière du capteur ferait aussi bien : ni zoom, ni courbure visible. */
    bool whole() const { return scale > .97f && scale < 1.01f && std::fabs(x) < .01f && std::fabs(y) < .01f && std::fabs(bend + curl) < .004f; }
};

/** @param trust part de l'image sur laquelle la mesure s'appuie : en dessous de 0,1, elle ne vaut rien. */
struct Survey {
    Frame frame;
    float trust = 0;
};

/**
 * Retrouve ce que montre le viseur dans une image RAW prise au même instant.
 *
 * @param view image du viseur en gris, entière, au même format que le capteur.
 * @param guess point de départ : ce que dit la focale, ou la mesure d'avant.
 */
Survey survey(const Shot& shot, const Sensor& sensor, const uint8_t* view, int width, int height, const Frame& guess, const Crew& crew);

}  // namespace fusion
