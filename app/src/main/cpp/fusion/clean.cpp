#include "develop.h"

namespace fusion {
namespace {

/** Part du détail fin toujours gardée : une image sans aucun grain paraît peinte. */
constexpr float LEFT = .22f;

/** Lumière en dessous de laquelle la racine carrée n'égalise plus le bruit. */
constexpr float DARK = .002f;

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

void clean(Picture& picture, const Plane<float>& weight, const Grain& grain, const Crew& crew) {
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
            const float *s = detail.soft.row(y), *p = detail.power.row(y), *w = weight.near(y / 2), *l = light.row(y);
            float* i = image.row(y);
            for (int x = 0; x < width; ++x) {
                const float expected = share * (grain.shot + grain.read / (square(l[x]) + DARK)) / w[std::min(x / 2, weight.width() - 1)];
                i[x] = s[x] + (i[x] - s[x]) * std::max(1 - strength * expected / (p[x] + 1e-10f), left);
            }
        });
    };
    shrink(luma, luma, .13f, 1.6f, LEFT);

    // Couleur : lissée à demi-taille, en suivant les contours de la clarté.
    const Plane<float> small = half(luma, crew);
    double images = 0;
    int places = 0;
    for (int y = 0; y < weight.height(); y += 16) for (int x = 0; x < weight.width(); x += 16, ++places) images += weight.row(y)[x];
    const float grainy = .6f * grain.shot / std::max(static_cast<float>(images / places), .1f);
    for (Plane<float>* color : {&picture.red, &picture.blue}) {
        shrink(*color, luma, .5f, 2.2f, 0);
        const Plane<float> tint = half(*color, crew);
        const Guided fit = guide(small, tint, 4, grainy + 5e-6f, crew);
        each(crew, height, [&](int y) {
            const Enlarged slope(fit.slope, 2, y), offset(fit.offset, 2, y);
            const float* l = luma.row(y);
            float* c = color->row(y);
            for (int x = 0; x < width; ++x) {
                const float smooth = slope.at(x) * l[x] + offset.at(x), apart = square(c[x] - smooth);
                // Un détail coloré que la clarté ne montre pas : bien au-dessus du bruit, il est vrai.
                c[x] = smooth + (c[x] - smooth) * apart / (apart + 5 * grainy + 1e-7f);
            }
        });
    }

    each(crew, height, [&](int y) {
        float *r = picture.red.row(y), *g = picture.green.row(y), *b = picture.blue.row(y);
        const float* l = luma.row(y);
        for (int x = 0; x < width; ++x) {
            const float green = l[x] - .25f * (r[x] + b[x]);
            r[x] = std::max(green + r[x], 0.f);
            b[x] = std::max(green + b[x], 0.f);
            g[x] = std::max(green, 0.f);
        }
    });
}

}  // namespace fusion
