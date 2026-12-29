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
        : shot_(shot), motion_(motion), mosaic_(sensor.mosaic), cells_(sensor.width / 2), rows_(sensor.height / 2), black_(sensor.black), scale_(1 / ((sensor.white - sensor.black) * shot.exposure)) {}

    /** Écrit une ligne du motif : quatre valeurs par carré, dans l'échelle de la référence. */
    void line(int y, Line& into) const {
        for (int x = 0, column = 0; x < cells_; x += Motion::TILE, ++column) {
            const int count = std::min(Motion::TILE, cells_ - x);
            float* const out[4] = {into.of(0) + x, into.of(1) + x, into.of(2) + x, into.of(3) + x};
            const std::array<float, 2> shift = motion_ ? motion_->at(column, y / Motion::TILE) : std::array<float, 2>{0, 0};
            if (shot_.ready.luma) {
                undo(static_cast<float>(x) + shift[0], static_cast<float>(y) + shift[1], count, out);
            } else if (motion_ && shot_.brief()) {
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

    /**
     * Lit une image développée : sa clarté et ses couleurs, puis sa courbe à l'envers. Chaque pixel a ses trois couleurs : elle se décale donc
     * d'un pixel à la fois, et non d'un carré entier.
     */
    void undo(float x, float y, int count, float* const (&out)[4]) const {
        /** Part du bleu, puis du rouge, dans chaque couleur (JFIF, BT.601), en 256e de seizième de niveau. */
        static constexpr int SHARES[3][2] = {{0, 5743}, {-1410, -2925}, {7258, 0}};
        const Developed& image = shot_.ready;
        const float exactX = std::clamp(2 * x, 0.f, static_cast<float>(2 * (cells_ - count))), exactY = std::clamp(2 * y, 0.f, static_cast<float>(2 * (rows_ - 1)));
        const bool between = shot_.brief();
        const int left = between ? static_cast<int>(exactX) : static_cast<int>(std::lround(exactX)), top = between ? static_cast<int>(exactY) : static_cast<int>(std::lround(exactY));
        std::array<int, Motion::TILE> level;
        std::array<float, Motion::TILE> light;
        for (int k = 0; k < 4; ++k) {
            const int start = left + (k & 1), row = top + (k >> 1);
            const auto& share = SHARES[mosaic_[k]];
            const auto read = [&](int column, int line) {
                const size_t side = static_cast<size_t>(line / 2) * image.side + static_cast<size_t>(column / 2) * image.step;
                const uint8_t *luma = image.luma + static_cast<size_t>(line) * image.stride + column, *blue = image.blue + side, *red = image.red + side;
                const auto look = [&](auto step) {
                    for (int i = 0; i < count; ++i) level[i] = std::clamp(16 * luma[2 * i] + ((share[0] * (blue[i * step] - 128) + share[1] * (red[i * step] - 128)) >> 8), 0, Developed::LEVELS - 1);
                };
                // Les couleurs sont presque toujours entrelacées : le compilateur en lit alors plusieurs à la fois.
                if (image.step == 2) look(std::integral_constant<int, 2>{});
                else look(image.step);
                for (int i = 0; i < count; ++i) light[i] = image.curve[level[i]] * scale_;
            };
            const float u = exactX - static_cast<float>(left), v = exactY - static_cast<float>(top);
            if (!between || (u == 0 && v == 0)) {
                read(start, row);
                std::copy_n(light.data(), count, out[k]);
                continue;
            }
            const int right = std::min(start + 1, 2 * (cells_ - count) + (k & 1)), bottom = std::min(row + 1, 2 * rows_ - 1);
            std::fill_n(out[k], count, 0.f);
            const auto add = [&](int column, int line, float weight) {
                read(column, line);
                for (int i = 0; i < count; ++i) out[k][i] += light[i] * weight;
            };
            add(start, row, (1 - u) * (1 - v)), add(right, row, u * (1 - v)), add(start, bottom, (1 - u) * v), add(right, bottom, u * v);
        }
    }

    const Shot& shot_;
    const Motion* motion_;
    Mosaic mosaic_;
    int cells_;
    int rows_;
    float black_;
    float scale_;
};

}  // namespace fusion
