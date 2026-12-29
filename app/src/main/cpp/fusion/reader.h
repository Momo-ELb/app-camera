#pragma once
#include "burst.h"

namespace fusion {

/** Deux images se comparent par petites fenêtres de cette demi-largeur : un pixel seul ne prouve rien. */
constexpr int HALF = 2;
constexpr int WINDOW = 2 * HALF + 1;

/** Quatre lignes de carrés, une par pixel du motif. */
struct Line {
    explicit Line(int cells) : values(static_cast<size_t>(cells) * 4), cells(cells) {}
    float* of(int k) { return values.data() + static_cast<size_t>(k) * cells; }
    std::vector<float> values;
    int cells;
};

/** Lit une image, carreau par carreau, à la place où le sujet s'y trouve. */
class Reader {
public:
    /** Une pose courte se lit entre les pixels : elle remplace seule la référence, et un demi-pixel d'écart se verrait. */
    Reader(const Shot& shot, const Sensor& sensor, const Motion* motion)
        : shot_(shot), motion_(motion), cells_(sensor.width / 2), rows_(sensor.height / 2), black_(sensor.black), scale_(1 / ((sensor.white - sensor.black) * shot.exposure)) {}

    /** Écrit une ligne du motif : quatre valeurs par carré, dans l'échelle de la référence. */
    void line(int y, Line& into) const {
        for (int x = 0, column = 0; x < cells_; x += Motion::TILE, ++column) {
            const int count = std::min(Motion::TILE, cells_ - x);
            float* const out[4] = {into.of(0) + x, into.of(1) + x, into.of(2) + x, into.of(3) + x};
            if (!motion_) {
                copy(x, y, count, out);
                continue;
            }
            const auto& shift = motion_->at(column, y / Motion::TILE);
            if (shot_.brief()) {
                blend(static_cast<float>(x) + shift[0], static_cast<float>(y) + shift[1], count, out);
            } else {
                copy(x + static_cast<int>(std::lround(shift[0])), y + static_cast<int>(std::lround(shift[1])), count, out);
            }
        }
    }

private:
    const uint16_t* pixels(int x, int y) const { return shot_.pixels + static_cast<size_t>(2 * y) * shot_.stride + 2 * x; }

    void copy(int x, int y, int count, float* const (&out)[4]) const {
        const uint16_t *top = pixels(x, y), *bottom = top + shot_.stride;
        for (int i = 0; i < count; ++i) {
            out[0][i] = (static_cast<float>(top[2 * i]) - black_) * scale_;
            out[1][i] = (static_cast<float>(top[2 * i + 1]) - black_) * scale_;
            out[2][i] = (static_cast<float>(bottom[2 * i]) - black_) * scale_;
            out[3][i] = (static_cast<float>(bottom[2 * i + 1]) - black_) * scale_;
        }
    }

    void blend(float x, float y, int count, float* const (&out)[4]) const {
        const int left = static_cast<int>(std::floor(x)), up = static_cast<int>(std::floor(y));
        const float u = x - static_cast<float>(left), v = y - static_cast<float>(up);
        const uint16_t* above = pixels(left, up);
        const uint16_t* below = up + 1 < rows_ ? above + 2 * static_cast<size_t>(shot_.stride) : above;
        const int last = 2 * (cells_ - 1 - left);
        for (int k = 0; k < 4; ++k) {
            const size_t start = (k & 1) + (k >> 1) * static_cast<size_t>(shot_.stride);
            const uint16_t *p = above + start, *q = below + start;
            for (int i = 0; i < count; ++i) {
                const int here = 2 * i, next = std::min(here + 2, last);
                const float high = static_cast<float>(p[here]) * (1 - u) + static_cast<float>(p[next]) * u, low = static_cast<float>(q[here]) * (1 - u) + static_cast<float>(q[next]) * u;
                out[k][i] = (high * (1 - v) + low * v - black_) * scale_;
            }
        }
    }

    const Shot& shot_;
    const Motion* motion_;
    int cells_;
    int rows_;
    float black_;
    float scale_;
};

}  // namespace fusion
