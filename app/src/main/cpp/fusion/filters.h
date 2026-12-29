#pragma once
#include "image.h"

namespace fusion {

/** Moyenne sur un carré de 2 × [reach] + 1 pixels. Le temps de calcul ne dépend pas de sa taille. */
void blur(const Plane<float>& in, Plane<float>& out, int reach, const Crew& crew);

/** Réduit de moitié, chaque pixel étant la moyenne de quatre. */
Plane<float> half(const Plane<float>& in, const Crew& crew);

/** Lisse [image] en gardant les contours de [guide]. Rend les deux cartes a et b : le résultat est a × guide + b. */
struct Guided {
    Plane<float> slope;
    Plane<float> offset;
};

/** @param strength variance en dessous de laquelle un détail du guide est effacé. */
Guided guide(const Plane<float>& guide, const Plane<float>& image, int reach, float strength, const Crew& crew);

/** Valeur d'une petite image agrandie [scale] fois, au pixel (x, y) de la grande. */
class Enlarged {
public:
    Enlarged(const Plane<float>& small, int scale, int y) : width_(small.width()), scale_(1.f / scale) {
        const float v = std::clamp((y + .5f) * scale_ - .5f, 0.f, static_cast<float>(small.height() - 1));
        const int top = static_cast<int>(v);
        above_ = small.row(top);
        below_ = small.near(top + 1);
        down_ = v - top;
    }

    float at(int x) const {
        const float u = std::clamp((x + .5f) * scale_ - .5f, 0.f, static_cast<float>(width_ - 1));
        const int left = static_cast<int>(u), right = std::min(left + 1, width_ - 1);
        const float k = u - left;
        return (above_[left] * (1 - k) + above_[right] * k) * (1 - down_) + (below_[left] * (1 - k) + below_[right] * k) * down_;
    }

private:
    int width_;
    float scale_;
    const float* above_;
    const float* below_;
    float down_;
};

}  // namespace fusion
