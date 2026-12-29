#include "develop.h"
#include "fast.h"

namespace fusion {
namespace {

/** La clarté locale se mesure sur une image quatre fois plus petite. */
constexpr int SMALL = 4;

constexpr float GRAY = .18f;
constexpr float FLOOR = 2e-4f;

/** Lumière, comparée à celle d'un gris moyen de 0,18, au-delà de laquelle l'écran montre du blanc. */
constexpr float WHITE = 2.2f;

/** Part de leur vivacité que perdent les couleurs chaudes. */
constexpr float WARM = .1f;

/** Une couleur trop vive pour l'écran doit perdre de sa clarté ou de sa vivacité : part de la seconde. */
constexpr float PALER = .35f;

/** Le soleil et les lampes s'entourent de blanc sur tant d'EV, avant la limite du capteur. */
constexpr float GLOW = 1.6f;

/** Netteté des détails moyens, comparée à celle des plus fins. */
constexpr float LEAVES = .4f;

/** Clarté vers laquelle le milieu de l'image est ramené, en EV autour du gris moyen. */
constexpr float MIDDLE = -.7f;

/** Un milieu plus clair que ça, en EV, laisse quand même redescendre le ciel. */
constexpr float SNOW = 2;

/** Une exposition automatique normale demande cet éclaircissement au développement ; le viseur peut en demander un autre, à tant d'EV. */
constexpr float USUAL = 1.35f;
constexpr float FARTHEST = 4;

/**
 * Jusqu'où le ciel et l'ombre peuvent s'écarter du gris moyen, en EV ; part de l'éclaircissement que l'app ose ; et de combien une
 * ombre peut monter : un vrai noir reste noir.
 */
struct Range {
    float high, low, lift, most;
};

Range range(Hdr hdr) { return hdr == Hdr::STRONG ? Range{1.2f, -2.6f, .65f, 4.2f} : Range{1.65f, -3.8f, .5f, 3.2f}; }

/**
 * Ramène à [most] EV ce qui en était à [far] du gris moyen. Une courbe garde le contraste d'un visage, une droite celui des nuages :
 * [straight] est la part de la droite.
 */
class Squeeze {
public:
    Squeeze() = default;
    Squeeze(float far, float most, float straight) : bend_(far > most ? (far - most) / (far * most) : 0), slope_(far > most ? most / far : 1), straight_(straight) {}
    float operator()(float ev) const { return ev * (straight_ * slope_ + (1 - straight_) / (1 + std::fabs(ev) * bend_)); }

private:
    float bend_ = 0, slope_ = 1, straight_ = 0;
};

struct Finish {
    float contrast, saturation, black, detail, sharpness;
};

Finish finish(const Style& style) {
    Finish f = style.look == Look::CONTRASTED ? Finish{1.66f, 1.36f, .003f, 1.25f, .75f} : Finish{1.48f, 1.25f, 0, 1.15f, .65f};
    // Une seule courbe pour toute l'image : avec le même contraste, les ombres se boucheraient.
    if (style.hdr == Hdr::OFF) f.contrast -= .1f, f.black *= .15f;
    return f;
}

/** Courbe finale : une seule formule, du noir au blanc, qui ne coupe jamais net. */
class Curve {
public:
    /** @param white lumière qui donne le blanc de l'écran. */
    Curve(const Finish& f, float white) : contrast_(f.contrast), black_(f.black), bend_(std::pow(GRAY, f.contrast) * (1 / GRAY - 1)), top_(1 / shape(std::log2(white))), share_(1 / (1 - f.black)) {}

    /** @param level logarithme en base 2 de la lumière. */
    float operator()(float level) const { return std::max((shape(level) * top_ - black_) * share_, 0.f); }

    /** Le chemin inverse : la lumière qui donne [tone]. */
    float level(float tone) const {
        const float v = std::min((tone / share_ + black_) / top_, .98f);
        return std::log2(bend_ * v / (1 - v)) / contrast_;
    }

private:
    float shape(float level) const {
        const float v = quickExp2(contrast_ * level);
        return v / (v + bend_);
    }
    float contrast_, black_, bend_, top_, share_;
};

/** Du code de l'écran, de 0 à 1, à la lumière. */
float decode(float x) { return x <= .04045f ? x / 12.92f : std::pow((x + .055f) / 1.055f, 2.4f); }

/** De la lumière au code de l'écran (courbe sRGB). */
float encode(float x) {
    const float bright = 1.055f * quickExp2(quickLog2(x) * (1 / 2.4f)) - .055f;
    return x <= .0031308f ? 12.92f * x : bright;
}

float highest(float a, float b, float c) { return std::max(std::max(a, b), c); }

float lowest(float a, float b, float c) { return std::min(std::min(a, b), c); }

float luminance(float r, float g, float b) { return .2126f * r + .7152f * g + .0722f * b; }

/**
 * L'objectif répand un peu de lumière partout : sans correction, rien n'est jamais noir, et un noir mal réglé tire sur le violet.
 * Chaque couleur perd donc ce voile, mesuré là où elle est la plus sombre. Ce qui dépasse la clarté moyenne ne change pas, et un
 * vrai brouillard reste.
 */
class Veil {
public:
    Veil(float darkest, float middle) : light_(std::clamp(.85f * darkest, 0.f, .2f * middle)), slope_(1 / std::max(middle, 1e-6f)) {}
    float operator()(float light) const { return light - light_ * square(std::clamp(1 - light * slope_, 0.f, 1.f)); }

private:
    float light_, slope_;
};

/** Mesure le voile d'une couleur sur l'image réduite. */
Veil veil(const Plane<float>& color) {
    std::vector<float> seen;
    seen.reserve(static_cast<size_t>(color.width() / 2 + 1) * (color.height() / 2 + 1));
    for (int y = 0; y < color.height(); y += 2) for (int x = 0; x < color.width(); x += 2) seen.push_back(color.row(y)[x]);
    const float darkest = rank(seen, .002);
    return {darkest, rank(seen, .5)};
}

/** Clarté locale : ce qui fait qu'un ciel est clair et une pièce sombre, sans le détail. En EV. */
struct Base {
    Guided fit;
    float dark, middle, bright;
};

Base measure(const Plane<float>& level, const Crew& crew) {
    // Deux lissages, un large et un serré : le premier garde l'ambiance, le second évite les halos.
    const int reach = std::max(2, std::min(level.width(), level.height()) / 14);
    Base base{Guide(level, reach, .55f, crew).self(), 0, 0, 0};
    const Guided near = Guide(level, std::max(1, reach / 4), .28f, crew).self();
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
    base.dark = rank(seen, .06), base.middle = rank(seen, .5), base.bright = rank(seen, .993);
    return base;
}

/** Ce qui change la lumière de toute l'image, une fois choisi. */
struct Tones {
    /** Éclaircissement, en EV. */
    float gain;
    /** Lumière qui donne le blanc de l'écran. */
    float white = WHITE;
    /** Clarté du milieu de l'image quand il est clair : la neige ou une feuille blanche ne doivent pas virer au gris. */
    float pivot = 0;
    float most = 1;
    Squeeze sky, shade;

    Tones(float gain, const Base& base, Hdr hdr, float limit) : gain(gain) {
        if (hdr != Hdr::OFF) {
            const Range r = range(hdr);
            pivot = std::clamp(base.middle + gain, 0.f, SNOW);
            sky = {base.bright + gain - pivot, std::max(r.high - pivot, .4f), .5f}, shade = {-base.dark - gain, -r.low, 0}, most = r.most;
        }
        // Sans pose courte, ce que le capteur n'a pas su mesurer est blanc : une photo simple n'a pas de ciel gris.
        if (hdr == Hdr::OFF || limit <= 1.05f) white = std::clamp(GRAY * std::exp2(hold(std::log2(limit) + gain)) * .98f, .7f, WHITE);
    }

    /** Le ciel redescend, l'ombre remonte. */
    float hold(float ev) const {
        const float held = ev > pivot ? pivot + sky(ev - pivot) : ev > 0 ? ev : shade(ev), rise = std::max(held - ev, 0.f);
        return std::min(held, ev) + rise / std::sqrt(1 + square(rise / most));
    }
};

Tones choose(const Finish& finish, const Base& base, const Style& style, float limit) {
    const float usual = std::log2(USUAL / GRAY);
    float gain = usual;
    if (style.seen >= 0) {
        // Le blanc dépend de l'éclaircissement, et l'inverse : trois tours suffisent.
        const float seen = decode(std::clamp(style.seen, .04f, .96f));
        for (int i = 0; i < 3; ++i) gain = std::clamp(Curve(finish, Tones(gain, base, style.hdr, limit).white).level(seen) - std::log2(GRAY) - base.middle, usual - FARTHEST, usual + FARTHEST);
    }
    // Un contre-jour laisse le sujet trop sombre : on remonte l'ensemble, mais jamais jusqu'à effacer l'ambiance.
    if (style.hdr != Hdr::OFF) gain += std::clamp(-range(style.hdr).lift * (base.middle + gain - MIDDLE), style.seen >= 0 ? 0.f : -.25f, 1.6f);
    return {gain, base, style.hdr, limit};
}

/** Bruit fixe et très faible : sans lui, un ciel uni montrerait des bandes. */
float dither(int x, int y) {
    uint32_t h = static_cast<uint32_t>(x) * 374761393u + static_cast<uint32_t>(y) * 668265263u;
    h = (h ^ (h >> 13)) * 1274126177u;
    return static_cast<float>((h >> 8) & 0xFFFF) * (1.f / 65536) - .5f;
}

}  // namespace

void render(Picture& picture, const Light& light, const Style& style, float scale, uint8_t* out, int stride, const Crew& crew) {
    const int width = picture.width(), height = picture.height();
    const auto& m = light.matrix;
    std::array<Plane<float>, 3> colors;
    for (Plane<float>& color : colors) color = Plane<float>(std::max(1, width / SMALL), std::max(1, height / SMALL));
    Plane<float>& small = colors[1];
    // Des racines carrées aux vraies couleurs, puis les mêmes en réduit.
    crew.rows(small.height(), [&](int from, int to) {
        for (int row = from; row < to; ++row) {
            const int end = row == small.height() - 1 ? height : (row + 1) * SMALL;
            for (Plane<float>& color : colors) std::fill_n(color.row(row), color.width(), 0.f);
            for (int y = row * SMALL; y < end; ++y) {
                float *r = picture.red.row(y), *g = picture.green.row(y), *b = picture.blue.row(y);
                for (int x = 0; x < width; ++x) {
                    const float red = square(r[x]), green = square(g[x]), blue = square(b[x]);
                    r[x] = m[0] * red + m[1] * green + m[2] * blue;
                    g[x] = m[3] * red + m[4] * green + m[5] * blue;
                    b[x] = m[6] * red + m[7] * green + m[8] * blue;
                }
                if (y >= (row + 1) * SMALL) continue;
                float *red = colors[0].row(row), *green = colors[1].row(row), *blue = colors[2].row(row);
                constexpr float share = 1.f / (SMALL * SMALL);
                for (int x = 0; x < small.width() * SMALL; ++x) red[x / SMALL] += r[x] * share, green[x / SMALL] += g[x] * share, blue[x / SMALL] += b[x] * share;
            }
        }
    });
    const Veil reds = veil(colors[0]), greens = veil(colors[1]), blues = veil(colors[2]);
    // La clarté prend la place du vert.
    crew.rows(small.height(), [&](int from, int to) {
        for (int y = from; y < to; ++y) {
            const float *r = colors[0].row(y), *b = colors[2].row(y);
            float* level = small.row(y);
            for (int x = 0; x < small.width(); ++x) level[x] = std::log2(std::max(luminance(reds(r[x]), greens(level[x]), blues(b[x])), 0.f) + FLOOR);
        }
    });

    const Finish f = finish(style);
    const Base base = measure(small, crew);
    const Tones tones = choose(f, base, style, picture.limit);
    const Curve curve(f, tones.white);
    const float gray = std::log2(GRAY), full = std::log2(.98f * picture.limit);
    Plane<float> luma(width, height), soft(width, height);
    crew.rows(height, [&](int from, int to) {
        std::vector<float> slope(width), offset(width), seen(width), tone(width);
        // Des copies : le compilateur voit qu'écrire l'image ne les change pas, et calcule huit pixels à la fois.
        const std::array<Veil, 3> veils{reds, greens, blues};
        const Tones held = tones;
        const Curve shape = curve;
        for (int y = from; y < to; ++y) {
            enlarge(base.fit.slope, SMALL, y, slope.data(), width);
            enlarge(base.fit.offset, SMALL, y, offset.data(), width);
            float *r = picture.red.row(y), *g = picture.green.row(y), *b = picture.blue.row(y), *l = luma.row(y);
            for (int x = 0; x < width; ++x) {
                r[x] = veils[0](r[x]), g[x] = veils[1](g[x]), b[x] = veils[2](b[x]);
                seen[x] = std::max(luminance(r[x], g[x], b[x]), 0.f);
                const float level = quickLog2(seen[x] + FLOOR), around = slope[x] * level + offset[x];
                tone[x] = shape(gray + held.hold(around + held.gain) + (level - around) * f.detail);
            }
            for (int x = 0; x < width; ++x) {
                // Plus c'est clair, plus la couleur s'efface : un blanc reste blanc. Tout près du noir, elle ne veut plus rien dire. La
                // peau et le bois se renforcent moins que le ciel et les feuilles.
                const float toned = tone[x], warm = std::clamp((r[x] - b[x]) / (highest(r[x], g[x], b[x]) + FLOOR), 0.f, 1.f);
                const float s = f.saturation * (1 - WARM * warm) * (1 - .35f * std::clamp((toned - .6f) * 2.5f, 0.f, 1.f)), k = s * toned / (seen[x] + FLOOR);
                const float red = toned + (r[x] - seen[x]) * k, green = toned + (g[x] - seen[x]) * k, blue = toned + (b[x] - seen[x]) * k;
                // Près de la limite du capteur, le soleil ou une lampe finissent en blanc, sans bord net. Une lampe rouge reste rouge :
                // il faut que les trois couleurs y soient.
                const float white = square(std::clamp(1 + (quickLog2(std::max(lowest(r[x], g[x], b[x]), 1e-6f)) - full) * (1 / GLOW), 0.f, 1.f));
                const float red1 = red + (1 - red) * white, green1 = green + (1 - green) * white, blue1 = blue + (1 - blue) * white;
                // Une couleur trop vive pour l'écran s'assombrit un peu et pâlit un peu, sans changer de teinte.
                const float peak = highest(red1, green1, blue1), over = std::clamp((peak - 1) / std::max(peak - toned, 1e-6f), 0.f, 1.f), darker = (1 - PALER) / std::max(peak, 1.f);
                r[x] = red1 * darker + (red1 + (toned - red1) * over) * PALER;
                g[x] = green1 * darker + (green1 + (toned - green1) * over) * PALER;
                b[x] = blue1 * darker + (blue1 + (toned - blue1) * over) * PALER;
            }
            for (float* color : {r, g, b}) {
                for (int x = 0; x < width; ++x) color[x] = encode(std::clamp(color[x], 0.f, 1.f));
            }
            for (int x = 0; x < width; ++x) l[x] = .25f * (r[x] + b[x]) + .5f * g[x];
        }
    });

    // Deux finesses : les cheveux, puis les feuilles.
    const int fine = std::max(1, static_cast<int>(std::lround(scale)));
    Plane<float> wide(width, height);
    blur(luma, soft, fine, crew);
    blur(soft, wide, 3 * fine, crew);
    crew.rows(height, [&](int from, int to) {
        // Des octets pourraient recouvrir n'importe quoi, même ces deux nombres : une copie rassure le compilateur.
        const int end = width;
        // Un aperçu est trop petit pour montrer ces détails : renforcer les siens le rendrait plus dur que la photo.
        const float strength = f.sharpness * 2, leaves = f.sharpness * LEAVES * std::min(scale, 1.f);
        for (int y = from; y < to; ++y) {
            const float *r = picture.red.row(y), *g = picture.green.row(y), *b = picture.blue.row(y), *l = luma.row(y), *s = soft.row(y), *w = wide.row(y);
            uint8_t* q = out + static_cast<size_t>(y) * stride;
            for (int x = 0; x < end; ++x) {
                const float edge = l[x] - s[x], add = std::clamp((edge - std::clamp(edge, -.004f, .004f)) * strength + (s[x] - w[x]) * leaves, -.09f, .09f), grain = dither(x, y) + .5f;
                const auto byte = [&](float v) { return static_cast<uint8_t>(static_cast<int>(std::clamp((v + add) * 255 + grain, 0.f, 255.f))); };
                q[4 * x] = byte(r[x]), q[4 * x + 1] = byte(g[x]), q[4 * x + 2] = byte(b[x]), q[4 * x + 3] = 255;
            }
        }
    });
}

}  // namespace fusion
