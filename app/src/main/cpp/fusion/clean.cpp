#include "develop.h"

namespace fusion {
namespace {

/** Part du détail fin toujours gardée : une image sans aucun grain paraît peinte. */
constexpr float LEFT = .22f;

/** Lumière en dessous de laquelle la racine carrée n'égalise plus le bruit. */
constexpr float DARK = .002f;

/** Un pas des images RAW les plus grossières, sur 10 bits. En dessous, le noir n'a pas de couleur fiable. */
constexpr float STEP = 1.f / 1023;

/** Fait passer une fonction sur chaque ligne, répartie entre les cœurs. */
template <typename F>
void each(const Crew& crew, int height, F line) {
    crew.rows(height, [&](int from, int to) {
        for (int y = from; y < to; ++y) line(y);
    });
}

/** Le détail fin d'une image, séparé de ce qui l'entoure, et son énergie locale. */
struct Detail {
    Plane<float> soft, power;
};

Detail split(const Plane<float>& image, const Crew& crew) {
    const int width = image.width(), height = image.height();
    Detail detail{Plane<float>(width, height), Plane<float>(width, height)};
    Plane<float> work(width, height);
    blur(image, detail.soft, 1, crew);
    each(crew, height, [&](int y) {
        const float *i = image.row(y), *s = detail.soft.row(y);
        float* w = work.row(y);
        for (int x = 0; x < width; ++x) w[x] = square(i[x] - s[x]);
    });
    blur(work, detail.power, 2, crew);
    return detail;
}

}  // namespace

Plane<float> remains(const Negative& negative, const Crop& crop, int step, const Crew& crew) {
    // Un carré du motif par pixel, ou un sur [step] : le bruit varie doucement.
    Plane<float> rest(std::max(1, crop.width / (2 * step)), std::max(1, crop.height / (2 * step)));
    crew.rows(rest.height(), [&](int from, int to) {
        std::vector<float> rise(negative.weight.width());
        for (int y = from; y < to; ++y) {
            const int line = std::min(crop.top / 2 + y * step, negative.weight.height() - 1);
            const uint8_t* weight = negative.weight.row(line);
            negative.grain.line(negative.weight.width(), negative.weight.height(), line, rise.data());
            float* out = rest.row(y);
            for (int x = 0; x < rest.width(); ++x) {
                const int column = std::min(crop.left / 2 + x * step, negative.weight.width() - 1);
                out[x] = rise[column] * 16 / static_cast<float>(std::max<int>(weight[column], 1));
            }
        }
    });
    return rest;
}

void clean(Picture& picture, const Plane<float>& rest, const Noise& noise, const Crew& crew) {
    const int width = picture.width(), height = picture.height();
    Plane<float> luma(width, height);

    // Le rouge et le bleu deviennent des écarts au vert : c'est là que le bruit se voit le plus, et le détail le moins.
    each(crew, height, [&](int y) {
        float *r = picture.red.row(y), *b = picture.blue.row(y), *l = luma.row(y);
        const float* g = picture.green.row(y);
        for (int x = 0; x < width; ++x) {
            l[x] = .25f * (r[x] + b[x]) + .5f * g[x];
            r[x] -= g[x];
            b[x] -= g[x];
        }
    });

    // Un détail plus faible que le bruit s'efface, un détail net reste entier.
    const auto shrink = [&](Plane<float>& image, const Plane<float>& light, float share, float strength, float left) {
        const Detail detail = split(image, crew);
        each(crew, height, [&](int y) {
            const float *s = detail.soft.row(y), *p = detail.power.row(y), *w = rest.near(y / 2), *l = light.row(y);
            float* i = image.row(y);
            for (int x = 0; x < width; ++x) {
                const float expected = share * (noise.shot + noise.read / (square(l[x]) + DARK)) * w[std::min(x / 2, rest.width() - 1)];
                i[x] = s[x] + (i[x] - s[x]) * std::max(1 - strength * expected / (p[x] + 1e-10f), left);
            }
        });
    };
    shrink(luma, luma, .13f, 1.6f, LEFT);

    // Couleur : lissée à demi-taille, en suivant les contours de la clarté.
    const Plane<float> small = half(luma, crew);
    std::vector<float> places;
    for (int y = 0; y < rest.height(); y += 16) for (int x = 0; x < rest.width(); x += 16) places.push_back(rest.row(y)[x]);
    const float grainy = .6f * noise.shot * std::min(rank(places, .6), 10.f);
    const Guide guide(small, 4, grainy + 5e-6f, crew);
    for (Plane<float>* color : {&picture.red, &picture.blue}) {
        shrink(*color, luma, .5f, 2.2f, 0);
        const Guided fit = guide.fit(half(*color, crew));
        crew.rows(height, [&](int from, int to) {
            std::vector<float> slope(width), offset(width);
            for (int y = from; y < to; ++y) {
                enlarge(fit.slope, 2, y, slope.data(), width);
                enlarge(fit.offset, 2, y, offset.data(), width);
                const float* l = luma.row(y);
                float* c = color->row(y);
                for (int x = 0; x < width; ++x) {
                    const float smooth = slope[x] * l[x] + offset[x], apart = square(c[x] - smooth);
                    // Un détail coloré que la clarté ne montre pas : bien au-dessus du bruit, il est vrai.
                    c[x] = smooth + (c[x] - smooth) * apart / (apart + 5 * grainy + 1e-7f);
                }
            }
        });
    }

    // Dans le noir complet, la couleur n'est que du bruit, et les tons l'amplifieraient : elle s'efface.
    const float black = 9 * (noise.read * rank(places, .6) + square(.5f * STEP));
    each(crew, height, [&](int y) {
        float *r = picture.red.row(y), *g = picture.green.row(y), *b = picture.blue.row(y);
        const float* l = luma.row(y);
        for (int x = 0; x < width; ++x) {
            const float light = square(square(l[x])), sure = light / (light + black), red = r[x] * sure, blue = b[x] * sure, green = l[x] - .25f * (red + blue);
            r[x] = std::max(green + red, 0.f);
            b[x] = std::max(green + blue, 0.f);
            g[x] = std::max(green, 0.f);
        }
    });
}

}  // namespace fusion
