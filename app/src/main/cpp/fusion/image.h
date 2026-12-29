#pragma once
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <memory>
#include <vector>

#include "crew.h"

namespace fusion {

/** Une image à un seul canal. Son contenu de départ est quelconque : chaque étape écrit tout avant de lire. */
template <typename T>
class Plane {
public:
    Plane() = default;
    Plane(int width, int height) : width_(width), height_(height), data_(new T[static_cast<size_t>(width) * height]) {}

    int width() const { return width_; }
    int height() const { return height_; }
    bool empty() const { return !data_; }
    T* row(int y) { return data_.get() + static_cast<size_t>(y) * width_; }
    const T* row(int y) const { return data_.get() + static_cast<size_t>(y) * width_; }

    /** La ligne la plus proche quand [y] sort de l'image. */
    const T* near(int y) const { return row(std::clamp(y, 0, height_ - 1)); }

private:
    int width_ = 0;
    int height_ = 0;
    std::unique_ptr<T[]> data_;
};

inline float square(float x) { return x * x; }

/** Passe de 0 à 1 entre [from] et [to], sans angle. */
inline float ramp(float x, float from, float to) {
    const float t = std::clamp((x - from) / (to - from), 0.f, 1.f);
    return t * t * (3 - 2 * t);
}

/** Valeur de rang [share], de 0 à 1. Change l'ordre de [values]. */
template <typename T>
T rank(std::vector<T>& values, double share) {
    const auto at = values.begin() + static_cast<std::ptrdiff_t>(static_cast<double>(values.size() - 1) * share);
    std::nth_element(values.begin(), at, values.end());
    return *at;
}

}  // namespace fusion
