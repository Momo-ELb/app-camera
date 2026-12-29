#include "reader.h"

namespace fusion {
namespace {

/**
 * Écart, comparé au bruit, au-delà duquel une image compte de moins en moins : elle est décalée de moins d'un carré, et adoucirait
 * les matières. Au-delà de [DIFFERENT], le sujet a bougé et elle ne compte plus.
 */
constexpr float SAME = 1.05f;
constexpr float DOUBT = 4;
constexpr float OTHER = 2.2f;
constexpr float DIFFERENT = 4.2f;

/**
 * Le même écart pour un carré seul, bien plus incertain : au-delà, c'est un point brillant que sa fenêtre ne voit pas. Le bruit ne
 * va jusque-là qu'une fois sur deux mille.
 */
constexpr float SPARK = 5;

/** Part du blanc où un pixel commence à saturer, puis ne dit plus rien. */
constexpr float FULL_FROM = .86f;
constexpr float FULL_TO = .97f;

/** Poids laissé à une référence saturée : il ne compte que si aucune pose courte ne la remplace. */
constexpr float LAST_RESORT = 1e-3f;
constexpr float EMPTY = 2 * LAST_RESORT;

/** Poids d'une lampe qui sature même la pose courte : on sait au moins qu'elle est plus claire que tout le reste, et sa couleur. */
constexpr float BLINDING = 4 * LAST_RESORT;

/** Part du blanc sous laquelle une pose courte n'apprend rien : il n'y reste que du bruit, coupé au noir. */
constexpr float DIM_FROM = .02f;
constexpr float DIM_TO = .08f;

/**
 * Deux images lues ligne par ligne, avec leur écart autour de chaque carré, divisé par le bruit qui l'expliquerait. Une ligne lue
 * sert aux cinq fenêtres qui la contiennent.
 */
class Pair {
public:
    Pair(const Reader& reference, const Reader& other, const Sensor& sensor, const Noise& noise, float exposure)
        : reference_(reference), other_(other), cells_(sensor.width / 2), rows_(sensor.height / 2),
          noise_{noise.shot * (1 + 1 / exposure), noise.read * (1 + 1 / square(exposure))},
          here_(WINDOW, Line(cells_)), there_(WINDOW, Line(cells_)), gaps_(static_cast<size_t>(cells_) * WINDOW), column_(static_cast<size_t>(cells_) + 2 * HALF) {}

    /** Avance à la ligne [y]. À appeler dans l'ordre des lignes. */
    void moveTo(int y) {
        for (int k = y == last_ + 1 ? HALF : -HALF; k <= HALF; ++k) fill(y + k);
        last_ = y;
    }

    /** Un pixel du motif, pour toute la ligne : dans la référence, puis dans l'autre image. */
    const float* here(int k) { return here_[slot(last_)].of(k); }
    const float* there(int k) { return there_[slot(last_)].of(k); }

    /** Écart de chaque carré seul, puis de la fenêtre qui l'entoure. */
    const float* alone() const { return gaps_.data() + static_cast<size_t>(slot(last_)) * cells_; }

    void apart(float* out) {
        float* column = column_.data() + HALF;
        std::copy_n(gaps_.data(), cells_, column);
        for (int k = 1; k < WINDOW; ++k) {
            const float* line = gaps_.data() + static_cast<size_t>(k) * cells_;
            for (int x = 0; x < cells_; ++x) column[x] += line[x];
        }
        for (int i = 1; i <= HALF; ++i) column[-i] = column[0], column[cells_ - 1 + i] = column[cells_ - 1];
        for (int x = 0; x < cells_; ++x) out[x] = (column[x - 2] + column[x - 1] + column[x] + column[x + 1] + column[x + 2]) * (1.f / (WINDOW * WINDOW));
    }

private:
    static int slot(int y) { return (y + WINDOW) % WINDOW; }

    void fill(int y) {
        const int line = std::clamp(y, 0, rows_ - 1);
        Line &r = here_[slot(y)], &o = there_[slot(y)];
        reference_.line(line, r);
        other_.line(line, o);
        float* out = gaps_.data() + static_cast<size_t>(slot(y)) * cells_;
        std::fill_n(out, cells_, 0.f);
        for (int k = 0; k < 4; ++k) {
            const float *p = r.of(k), *q = o.of(k);
            for (int x = 0; x < cells_; ++x) out[x] += square(p[x] - q[x]) / noise_.at(.5f * (p[x] + q[x])) * .25f;
        }
    }

    const Reader& reference_;
    const Reader& other_;
    int cells_, rows_;
    Noise noise_;
    std::vector<Line> here_, there_;
    std::vector<float> gaps_, column_;
    int last_ = -10;
};

float highest(float a, float b, float c, float d) { return std::max(std::max(a, b), std::max(c, d)); }

}  // namespace

Merger::Merger(const Shot& reference, const Sensor& sensor, const Crew& crew)
    : reference_(reference), sensor_(sensor), crew_(crew), sum_(sensor.width, sensor.height), weight_(sensor.width / 2, sensor.height / 2), grain_{sensor.noise} {
    crew_.rows(weight_.height(), [&](int from, int to) {
        const Reader reader(reference_, sensor_, nullptr);
        Line r(weight_.width());
        for (int y = from; y < to; ++y) {
            reader.line(y, r);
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

void Merger::add(const Shot& shot, const Motion& motion) {
    // Le modèle de bruit annoncé par le téléphone est une valeur par défaut : la rafale donne le vrai. Un mouvement ne peut que
    // l'exagérer, donc la plus basse mesure est la bonne.
    if (!shot.brief()) {
        const Grain found = measure(reference_, shot, motion, sensor_);
        const auto middling = [](const Grain& g) { return g.noise.at(.1f) * g.at(.5f); };
        if (!measured_ || middling(found) < middling(grain_)) grain_ = found;
        measured_ = true;
    }
    brief_ |= shot.brief();
    const float exposure = shot.exposure;
    const Noise expected{grain_.noise.shot * 2 / exposure, grain_.noise.read * 2 / square(exposure)};
    crew_.rows(weight_.height(), [&](int from, int to) {
        const Reader reference(reference_, sensor_, nullptr), other(shot, sensor_, &motion);
        const int width = weight_.width();
        Pair pair(reference, other, sensor_, grain_.noise, exposure);
        std::vector<float> apart(width), rise(width), share(width);
        for (int y = from; y < to; ++y) {
            pair.moveTo(y);
            pair.apart(apart.data());
            const float* alone = pair.alone();
            grain_.line(width, weight_.height(), y, rise.data());
            const float *ra = pair.here(0), *rb = pair.here(1), *rc = pair.here(2), *rd = pair.here(3);
            const float *oa = pair.there(0), *ob = pair.there(1), *oc = pair.there(2), *od = pair.there(3);
            float *top = sum_.row(2 * y), *bottom = sum_.row(2 * y + 1), *weight = weight_.row(y);
            for (int x = 0; x < width; ++x) {
                const float gap = apart[x] / rise[x], spark = std::max(alone[x] / rise[x] - SPARK, 0.f), same = (1 - ramp(gap, OTHER, DIFFERENT)) / ((1 + DOUBT * std::max(gap - SAME, 0.f)) * (1 + spark)), full = ramp(highest(ra[x], rb[x], rc[x], rd[x]), FULL_FROM, FULL_TO);
                share[x] = same * (1 - full) * (1 - ramp(highest(oa[x], ob[x], oc[x], od[x]) * exposure, FULL_FROM, FULL_TO)) * exposure;
            }
            if (shot.brief()) {
                for (int x = 0; x < width; ++x) {
                    const float most = highest(oa[x], ob[x], oc[x], od[x]), raw = most * exposure, full = ramp(highest(ra[x], rb[x], rc[x], rd[x]), FULL_FROM, FULL_TO);
                    share[x] *= ramp(raw, DIM_FROM, DIM_TO);
                    if (full == 0) continue;
                    // La référence est saturée : la première pose courte la remplace, si elle y est très claire. Les suivantes se
                    // comparent à elle.
                    float bright = ramp(most, .72f, .9f);
                    if (weight[x] > .1f) {
                        const float k = 1 / weight[x], a = top[2 * x] * k, b = top[2 * x + 1] * k, c = bottom[2 * x] * k, d = bottom[2 * x + 1] * k;
                        const float gap = .25f * (square(oa[x] - a) + square(ob[x] - b) + square(oc[x] - c) + square(od[x] - d));
                        bright *= 1 - ramp(gap / (expected.at(.25f * (a + b + c + d)) * rise[x]), 2.5f, 7);
                    }
                    const float blinding = ramp(raw, FULL_FROM, FULL_TO);
                    share[x] += bright * full * (1 - blinding) * exposure;
                    if (bright < 1 || weight[x] > BLINDING) continue;
                    // Rien de sûr jusqu'ici : cette pose repart de zéro.
                    if (blinding == 1) share[x] = BLINDING;
                    if (share[x] >= BLINDING) top[2 * x] = top[2 * x + 1] = bottom[2 * x] = bottom[2 * x + 1] = weight[x] = 0;
                }
            }
            for (int x = 0; x < width; ++x) {
                const float w = share[x];
                top[2 * x] += oa[x] * w, top[2 * x + 1] += ob[x] * w, bottom[2 * x] += oc[x] * w, bottom[2 * x + 1] += od[x] * w;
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
    // Avec des poses courtes, un carré saturé dont elles montrent autre chose (le sujet a bougé) prend la lumière de ses voisins.
    // Si eux non plus ne la connaissent pas, il devient blanc, et non rose comme le voudrait la white balance.
    if (!brief_) return std::move(sum_);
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
                const auto fill = [&](int k) { return found >= 2 ? light[k] / static_cast<float>(found) : white / gains[sensor_.mosaic[k]]; };
                top[0] = fill(0), top[1] = fill(1), bottom[0] = fill(2), bottom[1] = fill(3);
            }
        }
    });
    return std::move(sum_);
}

}  // namespace fusion
