#pragma once
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <functional>
#include <memory>
#include <thread>
#include <vector>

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

/** Partage les lignes d'une image entre les cœurs du téléphone. */
class Crew {
public:
    explicit Crew(int size = 0) : size_(size > 0 ? size : std::max(1u, std::thread::hardware_concurrency())) {}

    /** Appelle [work] avec des bandes de lignes, une par cœur. Rend la main quand toutes sont faites. */
    void rows(int count, const std::function<void(int from, int to)>& work) const {
        const int hands = std::min(size_, std::max(1, count / 8));
        std::vector<std::thread> helpers;
        helpers.reserve(hands);
        for (int i = 1; i < hands; ++i) {
            helpers.emplace_back([&, i] { work(share(count, i, hands), share(count, i + 1, hands)); });
        }
        work(0, share(count, 1, hands));
        for (auto& helper : helpers) helper.join();
    }

private:
    static int share(int count, int i, int of) { return static_cast<int>(static_cast<int64_t>(count) * i / of); }
    int size_;
};

inline float square(float x) { return x * x; }

/** Passe de 0 à 1 entre [from] et [to], sans angle. */
inline float ramp(float x, float from, float to) {
    const float t = std::clamp((x - from) / (to - from), 0.f, 1.f);
    return t * t * (3 - 2 * t);
}

}  // namespace fusion
