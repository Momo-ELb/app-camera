#include "develop.h"

namespace fusion {
namespace {

/** La clarté locale se mesure sur une image quatre fois plus petite. */
constexpr int SMALL = 4;

constexpr float GRAY = .18f;
constexpr float FLOOR = 2e-4f;

/** Lumière, comparée à celle d'un gris moyen de 0,18, au-delà de laquelle l'écran montre du blanc. */
constexpr float WHITE = 2.2f;

/** Une exposition automatique normale demande cet éclaircissement au développement. */
constexpr float USUAL = 1.35f;

/**
 * Jusqu'où le ciel et l'ombre peuvent s'écarter du gris moyen, en EV ; part de l'éclaircissement que l'app ose ; et de combien une
 * ombre peut monter : un vrai noir reste noir.
 */
struct Range {
    float high, low, lift, most;
};

Range range(Hdr hdr) { return hdr == Hdr::STRONG ? Range{1.15f, -1.7f, .72f, 4.2f} : Range{1.8f, -2.5f, .55f, 3.2f}; }

struct Finish {
    float contrast, saturation, black, detail, sharpness;
};

Finish finish(const Style& style) {
    Finish f = style.look == Look::CONTRASTED ? Finish{1.48f, 1.16f, .006f, 1.16f, .55f} : Finish{1.16f, 1.05f, 0, 1.05f, .42f};
    // Une seule courbe pour toute l'image : avec le même contraste, les ombres se boucheraient.
    if (style.hdr == Hdr::OFF) f.contrast -= .1f, f.black *= .15f;
    return f;
}

/** Courbe finale : une seule formule, du noir au blanc, qui ne coupe jamais net. */
class Curve {
public:
    /** @param white lumière qui donne le blanc de l'écran. */
    Curve(const Finish& f, float white) : contrast_(f.contrast), black_(f.black), bend_(std::pow(GRAY, f.contrast) * (1 / GRAY - 1)), top_(1 / shape(white)) {}
    float operator()(float light) const { return std::max((shape(light) * top_ - black_) / (1 - black_), 0.f); }

private:
    float shape(float x) const {
        const float v = std::pow(std::max(x, 0.f), contrast_);
        return v / (v + bend_);
    }
    float contrast_, black_, bend_, top_;
};

float encode(float x) { return x <= .0031308f ? 12.92f * x : 1.055f * std::pow(x, 1 / 2.4f) - .055f; }

/** Une fonction lente, calculée d'avance. Le pas est plus fin dans l'ombre, là où l'œil voit les marches. */
class Table {
public:
    template <typename F>
    Table(float top, F f) : top_(top), values_(SIZE + 2) {
        for (int i = 0; i < SIZE + 2; ++i) values_[i] = f(top * square(static_cast<float>(i) / SIZE));
    }
    float operator()(float x) const {
        const float at = std::sqrt(std::clamp(x / top_, 0.f, 1.f)) * SIZE;
        const int i = static_cast<int>(at);
        return values_[i] + (values_[i + 1] - values_[i]) * (at - i);
    }

private:
    static constexpr int SIZE = 4096;
    float top_;
    std::vector<float> values_;
};

float luminance(float r, float g, float b) { return .2126f * r + .7152f * g + .0722f * b; }

/** Clarté locale : ce qui fait qu'un ciel est clair et une pièce sombre, sans le détail. En EV. */
struct Base {
    Guided fit;
    float dark, middle, bright;
};

Base measure(const Plane<float>& level, const Crew& crew) {
    // Deux lissages, un large et un serré : le premier garde l'ambiance, le second évite les halos.
    const int reach = std::max(2, std::min(level.width(), level.height()) / 14);
    Base base{guide(level, level, reach, .55f, crew), 0, 0, 0};
    const Guided near = guide(level, level, std::max(1, reach / 4), .28f, crew);
    crew.rows(level.height(), [&](int from, int to) {
        for (int y = from; y < to; ++y) {
            float *a = base.fit.slope.row(y), *b = base.fit.offset.row(y);
            const float *c = near.slope.row(y), *d = near.offset.row(y);
            for (int x = 0; x < level.width(); ++x) a[x] = .6f * a[x] + .4f * c[x], b[x] = .6f * b[x] + .4f * d[x];
        }
    });
    std::vector<float> seen;
    seen.reserve(static_cast<size_t>(level.width() / 3 + 1) * (level.height() / 3 + 1));
    for (int y = 0; y < level.height(); y += 3) {
        for (int x = 0; x < level.width(); x += 3) seen.push_back(base.fit.slope.row(y)[x] * level.row(y)[x] + base.fit.offset.row(y)[x]);
    }
    const auto rank = [&](double share) {
        auto at = seen.begin() + static_cast<long>((seen.size() - 1) * share);
        std::nth_element(seen.begin(), at, seen.end());
        return *at;
    };
    base.dark = rank(.06), base.middle = rank(.5), base.bright = rank(.993);
    return base;
}

/** Bruit fixe et très faible : sans lui, un ciel uni montrerait des bandes. */
float dither(int x, int y) {
    uint32_t h = static_cast<uint32_t>(x) * 374761393u + static_cast<uint32_t>(y) * 668265263u;
    h = (h ^ (h >> 13)) * 1274126177u;
    return static_cast<float>((h >> 8) & 0xFFFF) * (1.f / 65536) - .5f;
}

}  // namespace

void render(Picture& picture, const Light& light, const Style& style, uint8_t* out, int stride, const Crew& crew) {
    const int width = picture.width(), height = picture.height();
    const auto& m = light.matrix;
    Plane<float> small(std::max(1, width / SMALL), std::max(1, height / SMALL));
    // Des racines carrées aux vraies couleurs, puis la clarté réduite.
    crew.rows(small.height(), [&](int from, int to) {
        for (int row = from; row < to; ++row) {
            const int end = row == small.height() - 1 ? height : (row + 1) * SMALL;
            std::vector<float> total(small.width(), 0.f);
            for (int y = row * SMALL; y < end; ++y) {
                float *r = picture.red.row(y), *g = picture.green.row(y), *b = picture.blue.row(y);
                for (int x = 0; x < width; ++x) {
                    const float red = square(r[x]), green = square(g[x]), blue = square(b[x]);
                    r[x] = m[0] * red + m[1] * green + m[2] * blue;
                    g[x] = m[3] * red + m[4] * green + m[5] * blue;
                    b[x] = m[6] * red + m[7] * green + m[8] * blue;
                }
                if (y < (row + 1) * SMALL) {
                    for (int x = 0; x < small.width() * SMALL; ++x) total[x / SMALL] += luminance(r[x], g[x], b[x]);
                }
            }
            for (int x = 0; x < small.width(); ++x) small.row(row)[x] = std::log2(std::max(total[x] / (SMALL * SMALL), 0.f) + FLOOR);
        }
    });

    const Finish f = finish(style);
    const Base base = measure(small, crew);
    const float usual = std::log2(USUAL / GRAY) + style.exposure;
    float gain = usual, high = 1, low = 1, most = 1;
    if (style.hdr != Hdr::OFF) {
        const Range r = range(style.hdr);
        // Un contre-jour laisse le sujet trop sombre : on remonte l'ensemble, mais jamais jusqu'à effacer l'ambiance.
        gain += std::clamp(-r.lift * (base.middle + usual - style.exposure + .4f), -.25f, 1.6f);
        high = std::min(1.f, r.high / std::max(base.bright + gain, .01f));
        most = r.most;
        low = base.dark + gain < 0 ? std::min(1.f, r.low / std::min(base.dark + gain, -.01f)) : 1.f;
    }

    // Sans pose courte, ce que le capteur n'a pas su mesurer est blanc : une photo simple n'a pas de ciel gris.
    const float white = picture.limit > 1.05f && style.hdr != Hdr::OFF ? WHITE : std::clamp(GRAY * std::exp2((std::log2(picture.limit) + gain) * high) * .98f, .7f, WHITE);
    const Table curve(64.f, Curve(f, white)), code(1.f, encode);
    Plane<float> luma(width, height), soft(width, height);
    crew.rows(height, [&](int from, int to) {
        for (int y = from; y < to; ++y) {
            const Enlarged slope(base.fit.slope, SMALL, y), offset(base.fit.offset, SMALL, y);
            float *r = picture.red.row(y), *g = picture.green.row(y), *b = picture.blue.row(y), *l = luma.row(y);
            for (int x = 0; x < width; ++x) {
                const float seen = std::max(luminance(r[x], g[x], b[x]), 0.f), level = std::log2(seen + FLOOR);
                const float around = slope.at(x) * level + offset.at(x);
                float ev = around + gain;
                const float up = 1 / (1 + std::exp(-2.2f * ev)), change = ev * (high * up + low * (1 - up)) - ev;
                ev += change > 0 ? change / std::sqrt(1 + square(change / most)) : change;
                const float lit = GRAY * std::exp2(ev + (level - around) * f.detail), toned = curve(lit), k = toned / (seen + 1e-7f);
                // Plus c'est clair, plus la couleur s'efface : un blanc reste blanc.
                const float s = f.saturation * (1 - .35f * std::clamp((toned - .6f) * 2.5f, 0.f, 1.f));
                float red = toned + (r[x] * k - toned) * s, green = toned + (g[x] * k - toned) * s, blue = toned + (b[x] * k - toned) * s;
                // Tout près de la limite du capteur, une lampe ou le soleil finissent en blanc, sans bord net.
                const float full = ramp(std::max({r[x], g[x], b[x]}), .84f * picture.limit, .99f * picture.limit);
                red += (1 - red) * full, green += (1 - green) * full, blue += (1 - blue) * full;
                const float peak = std::max({red, green, blue});
                if (peak > 1 && peak > toned) {
                    const float over = std::min((peak - 1) / (peak - toned), 1.f);
                    red += (toned - red) * over, green += (toned - green) * over, blue += (toned - blue) * over;
                }
                r[x] = code(red), g[x] = code(green), b[x] = code(blue);
                l[x] = .25f * (r[x] + b[x]) + .5f * g[x];
            }
        }
    });

    blur(luma, soft, 1, crew);
    crew.rows(height, [&](int from, int to) {
        for (int y = from; y < to; ++y) {
            const float *r = picture.red.row(y), *g = picture.green.row(y), *b = picture.blue.row(y), *l = luma.row(y), *s = soft.row(y);
            uint8_t* q = out + static_cast<size_t>(y) * stride;
            for (int x = 0; x < width; ++x) {
                const float edge = l[x] - s[x], firm = std::max(std::fabs(edge) - .004f, 0.f);
                const float add = std::copysign(std::min(firm * f.sharpness * 2, .07f), edge), grain = dither(x, y);
                const auto byte = [&](float v) { return static_cast<uint8_t>(std::clamp((v + add) * 255 + grain + .5f, 0.f, 255.f)); };
                q[4 * x] = byte(r[x]), q[4 * x + 1] = byte(g[x]), q[4 * x + 2] = byte(b[x]), q[4 * x + 3] = 255;
            }
        }
    });
}

}  // namespace fusion
