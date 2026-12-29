#include "burst.h"

namespace fusion {
namespace {

constexpr int TILE = Motion::TILE;

/** Deux images se comparent par petites fenêtres de cette demi-largeur : un pixel seul ne prouve rien. */
constexpr int HALF = 2;
constexpr int WINDOW = 2 * HALF + 1;

/** Écart, comparé au bruit, à partir duquel une image compte moins, puis plus du tout. */
constexpr float SAME = 1.7f;
constexpr float DIFFERENT = 4.2f;

/** Part du blanc où un pixel commence à saturer, puis ne dit plus rien. */
constexpr float FULL_FROM = .86f;
constexpr float FULL_TO = .97f;

/** Poids laissé à une référence saturée : il ne compte que si aucune pose courte ne la remplace. */
constexpr float LAST_RESORT = 1e-3f;
constexpr float EMPTY = 2 * LAST_RESORT;

/** Une fenêtre sans mouvement donne 1 en moyenne ; ce rang bas ignore les bords mal superposés. */
constexpr double QUIET_RANK = .35;
constexpr float QUIET_VALUE = .95f;

}  // namespace

/** Lit une image, carreau par carreau, à la place où le sujet s'y trouve. */
class Reader {
public:
    /** Une pose courte se lit entre les pixels : elle remplace seule la référence, et un demi-pixel d'écart se verrait. */
    Reader(const Shot& shot, const Sensor& sensor, const Motion* motion)
        : shot_(shot), motion_(motion), cells_(sensor.width / 2), rows_(sensor.height / 2), black_(sensor.black), scale_(1 / ((sensor.white - sensor.black) * shot.exposure)) {}

    /** Écrit une ligne du motif : quatre valeurs par carré, dans l'échelle de la référence. */
    void line(int y, float* a, float* b, float* c, float* d) const {
        for (int x = 0, column = 0; x < cells_; x += TILE, ++column) {
            const int count = std::min(TILE, cells_ - x);
            float* const out[4] = {a + x, b + x, c + x, d + x};
            if (!motion_) {
                copy(x, y, count, out);
                continue;
            }
            const auto& shift = motion_->at(column, y / TILE);
            if (shot_.exposure >= 1) {
                copy(x + static_cast<int>(std::lround(shift[0])), y + static_cast<int>(std::lround(shift[1])), count, out);
            } else {
                blend(x + shift[0], y + shift[1], count, out);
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
        const float u = x - left, v = y - up;
        const uint16_t* above = pixels(left, up);
        const uint16_t* below = up + 1 < rows_ ? above + 2 * static_cast<size_t>(shot_.stride) : above;
        const int last = 2 * (cells_ - 1 - left);
        for (int k = 0; k < 4; ++k) {
            const size_t start = (k & 1) + (k >> 1) * static_cast<size_t>(shot_.stride);
            const uint16_t *p = above + start, *q = below + start;
            for (int i = 0; i < count; ++i) {
                const int here = 2 * i, next = std::min(here + 2, last);
                const float high = p[here] * (1 - u) + p[next] * u, low = q[here] * (1 - u) + q[next] * u;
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

namespace {

/** Quatre lignes de carrés, une par pixel du motif. */
struct Line {
    explicit Line(int cells) : values(static_cast<size_t>(cells) * 4), cells(cells) {}
    float* of(int k) { return values.data() + static_cast<size_t>(k) * cells; }
    std::vector<float> values;
    int cells;
};

/** Écart de chaque carré entre deux images, divisé par le bruit qui l'expliquerait. */
class Gap {
public:
    Gap(const Reader& reference, const Reader& other, const Sensor& sensor, float exposure)
        : reference_(reference), other_(other), cells_(sensor.width / 2), rows_(sensor.height / 2),
          shot_(sensor.shot * (1 + 1 / exposure)), read_(sensor.read * (1 + 1 / (exposure * exposure))),
          r_(cells_), o_(cells_), ring_(static_cast<size_t>(cells_) * WINDOW), column_(cells_) {}

    /** Prépare la fenêtre centrée sur la ligne [y]. À appeler dans l'ordre des lignes. */
    void moveTo(int y) {
        if (y != last_ + 1 || last_ < 0) {
            for (int k = -HALF; k <= HALF; ++k) fill(y + k);
        } else {
            fill(y + HALF);
        }
        last_ = y;
        for (int x = 0; x < cells_; ++x) {
            float total = 0;
            for (int k = 0; k < WINDOW; ++k) total += ring_[static_cast<size_t>(k) * cells_ + x];
            column_[x] = total;
        }
    }

    /** Moyenne de la fenêtre, pour toute la ligne. */
    void mean(float* out) const {
        float total = 0;
        for (int x = -HALF; x <= HALF; ++x) total += column_[std::clamp(x, 0, cells_ - 1)];
        for (int x = 0; x < cells_; ++x) {
            out[x] = total * (1.f / (WINDOW * WINDOW));
            total += column_[std::min(x + HALF + 1, cells_ - 1)] - column_[std::max(x - HALF, 0)];
        }
    }

private:
    void fill(int y) {
        const int line = std::clamp(y, 0, rows_ - 1);
        reference_.line(line, r_.of(0), r_.of(1), r_.of(2), r_.of(3));
        other_.line(line, o_.of(0), o_.of(1), o_.of(2), o_.of(3));
        float* out = ring_.data() + static_cast<size_t>((y + WINDOW) % WINDOW) * cells_;
        std::fill(out, out + cells_, 0.f);
        for (int k = 0; k < 4; ++k) {
            const float* r = r_.of(k);
            const float* o = o_.of(k);
            for (int x = 0; x < cells_; ++x) {
                const float light = std::max(.5f * (r[x] + o[x]), 0.f);
                out[x] += square(r[x] - o[x]) / (shot_ * light + read_) * .25f;
            }
        }
    }

    const Reader& reference_;
    const Reader& other_;
    int cells_, rows_;
    float shot_, read_;
    Line r_, o_;
    std::vector<float> ring_, column_;
    int last_ = -10;
};

}  // namespace

Merger::Merger(const Shot& reference, const Sensor& sensor, const Crew& crew)
    : reference_(reference), sensor_(sensor), crew_(crew), sum_(sensor.width, sensor.height), weight_(sensor.width / 2, sensor.height / 2) {
    crew_.rows(weight_.height(), [&](int from, int to) {
        const Reader reader(reference_, sensor_, nullptr);
        Line r(weight_.width());
        for (int y = from; y < to; ++y) {
            reader.line(y, r.of(0), r.of(1), r.of(2), r.of(3));
            float* top = sum_.row(2 * y);
            float* bottom = sum_.row(2 * y + 1);
            float* weight = weight_.row(y);
            for (int x = 0; x < weight_.width(); ++x) {
                const float a = r.of(0)[x], b = r.of(1)[x], c = r.of(2)[x], d = r.of(3)[x];
                const float full = ramp(std::max({a, b, c, d}), FULL_FROM, FULL_TO), w = 1 - full * (1 - LAST_RESORT);
                top[2 * x] = a * w, top[2 * x + 1] = b * w, bottom[2 * x] = c * w, bottom[2 * x + 1] = d * w;
                weight[x] = w;
            }
        }
    });
}

float Merger::measure(const Shot& shot, const Motion& motion) const {
    const Reader reference(reference_, sensor_, nullptr), other(shot, sensor_, &motion);
    std::vector<float> seen, line(weight_.width());
    Gap gap(reference, other, sensor_, shot.exposure);
    for (int y = HALF + 6; y < weight_.height() - HALF; y += 24) {
        gap.moveTo(y);
        gap.mean(line.data());
        for (int x = HALF; x < weight_.width() - HALF; x += 6) seen.push_back(line[x]);
    }
    const auto rank = seen.begin() + static_cast<long>(seen.size() * QUIET_RANK);
    std::nth_element(seen.begin(), rank, seen.end());
    return std::clamp(*rank / QUIET_VALUE, .2f, 12.f);
}

void Merger::add(const Shot& shot, const Motion& motion) {
    // Le modèle de bruit annoncé par le téléphone est une valeur par défaut : la rafale donne le vrai.
    if (shot.exposure == 1) {
        const float measured = measure(shot, motion);
        noise_ = noise_ == 0 ? measured : std::min(noise_, measured);
    }
    const float noise = noise_ == 0 ? 1 : noise_;
    crew_.rows(weight_.height(), [&](int from, int to) {
        const Reader reference(reference_, sensor_, nullptr), other(shot, sensor_, &motion);
        Gap gap(reference, other, sensor_, shot.exposure);
        Line r(weight_.width()), o(weight_.width());
        std::vector<float> apart(weight_.width());
        const float shot_ = sensor_.shot * noise * 2 / shot.exposure, read_ = sensor_.read * noise * 2 / square(shot.exposure);
        for (int y = from; y < to; ++y) {
            gap.moveTo(y);
            gap.mean(apart.data());
            reference.line(y, r.of(0), r.of(1), r.of(2), r.of(3));
            other.line(y, o.of(0), o.of(1), o.of(2), o.of(3));
            float* top = sum_.row(2 * y);
            float* bottom = sum_.row(2 * y + 1);
            float* weight = weight_.row(y);
            for (int x = 0; x < weight_.width(); ++x) {
                const float a = o.of(0)[x], b = o.of(1)[x], c = o.of(2)[x], d = o.of(3)[x];
                const float most = std::max({a, b, c, d}), seen = std::max({r.of(0)[x], r.of(1)[x], r.of(2)[x], r.of(3)[x]});
                const float same = 1 - ramp(apart[x] / noise, SAME, DIFFERENT);
                // La référence est saturée : la première pose courte la remplace, si elle y est très claire. Les suivantes se
                // comparent à elle.
                const float full = ramp(seen, FULL_FROM, FULL_TO);
                float bright = ramp(most, .72f, .9f);
                if (full > 0 && weight[x] > .1f) {
                    const float k = 1 / weight[x], ma = top[2 * x] * k, mb = top[2 * x + 1] * k, mc = bottom[2 * x] * k, md = bottom[2 * x + 1] * k;
                    const float light = .25f * (ma + mb + mc + md), expected = shot_ * light + read_;
                    bright *= 1 - ramp((square(a - ma) + square(b - mb) + square(c - mc) + square(d - md)) * .25f / expected, 2.5f, 7);
                }
                const float own = 1 - ramp(most * shot.exposure, FULL_FROM, FULL_TO);
                const float w = (same * (1 - full) + bright * full) * own * shot.exposure;
                top[2 * x] += a * w, top[2 * x + 1] += b * w, bottom[2 * x] += c * w, bottom[2 * x + 1] += d * w;
                weight[x] += w;
            }
        }
    });
}

Plane<float> Merger::finish(const std::array<float, 3>& gains) {
    const int width = weight_.width(), height = weight_.height();
    crew_.rows(height, [&](int from, int to) {
        for (int y = from; y < to; ++y) {
            float* top = sum_.row(2 * y);
            float* bottom = sum_.row(2 * y + 1);
            const float* weight = weight_.row(y);
            for (int x = 0; x < width; ++x) {
                const float k = 1 / weight[x];
                top[2 * x] *= k, top[2 * x + 1] *= k, bottom[2 * x] *= k, bottom[2 * x + 1] *= k;
            }
        }
    });
    // Un carré saturé que rien n'a remplacé prend la lumière de ses voisins, si une pose courte l'a mesurée. Sinon il devient
    // blanc, et non rose comme le voudrait la white balance.
    const float white = std::max({gains[0], gains[1], gains[2]});
    crew_.rows(height, [&](int from, int to) {
        for (int y = from; y < to; ++y) {
            for (int x = 0; x < width; ++x) {
                if (weight_.row(y)[x] > EMPTY) continue;
                float light[4] = {0, 0, 0, 0};
                int found = 0;
                for (int reach = 1; reach <= 3 && found < 2; ++reach) {
                    for (int j = std::max(y - reach, 0); j <= std::min(y + reach, height - 1); ++j) {
                        for (int i = std::max(x - reach, 0); i <= std::min(x + reach, width - 1); ++i) {
                            const float *top = sum_.row(2 * j) + 2 * i, *bottom = sum_.row(2 * j + 1) + 2 * i;
                            if (weight_.row(j)[i] <= EMPTY || std::max({top[0], top[1], bottom[0], bottom[1]}) < 1) continue;
                            light[0] += top[0], light[1] += top[1], light[2] += bottom[0], light[3] += bottom[1];
                            ++found;
                        }
                    }
                }
                float *top = sum_.row(2 * y) + 2 * x, *bottom = sum_.row(2 * y + 1) + 2 * x;
                const auto fill = [&](int k) { return found >= 2 ? light[k] / found : white / gains[sensor_.mosaic[k]]; };
                top[0] = fill(0), top[1] = fill(1), bottom[0] = fill(2), bottom[1] = fill(3);
            }
        }
    });
    return std::move(sum_);
}

}  // namespace fusion
