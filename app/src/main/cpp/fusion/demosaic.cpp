#include "develop.h"

namespace fusion {
namespace {

/** Fenêtre où l'on juge si la matière est horizontale ou verticale. */
constexpr int LOOK = 2;

/** Lignes calculées en plus de chaque côté d'une bande : le voisinage que demandent toutes les étapes. */
constexpr int MARGIN = 8;

/** Une bande de lignes, avec sa marge, lue par numéro de ligne de l'image. */
class Band {
public:
    Band(int width, int from, int to) : top_(from - MARGIN), plane_(width, to - from + 2 * MARGIN) {}
    float* row(int y) { return plane_.row(y - top_); }

private:
    int top_;
    Plane<float> plane_;
};

}  // namespace

Picture demosaic(const Plane<float>& mosaic, const Mosaic& pattern, const Light& light, float limit, const Crew& crew) {
    const int width = mosaic.width(), height = mosaic.height();
    Picture out{Plane<float>(width, height), Plane<float>(width, height), Plane<float>(width, height), limit};
    const auto color = [&](int x, int y) { return pattern[(y & 1) * 2 + (x & 1)]; };
    // Un pixel au-delà du bord est remplacé par son symétrique : il a la même couleur.
    const auto mirror = [](int i, int size) { return i < 0 ? -i : i >= size ? 2 * size - 2 - i : i; };

    crew.rows(height, [&](int from, int to) {
        Band raw(width + 2 * MARGIN, from, to), flat(width, from, to), upright(width, from, to), split(width, from, to);
        for (int y = from - MARGIN; y < to + MARGIN; ++y) {
            const float* p = mosaic.row(mirror(y, height));
            float* q = raw.row(y) + MARGIN;
            const float even = light.gains[color(0, y & 1)], odd = light.gains[color(1, y & 1)];
            for (int x = 0; x < width; ++x) q[x] = std::sqrt(std::clamp(p[x] * (x & 1 ? odd : even), 0.f, limit));
            for (int x = 1; x <= MARGIN; ++x) q[-x] = q[x], q[width - 1 + x] = q[width - 1 - x];
        }
        // Écart entre le vert et l'autre couleur, supposé d'abord horizontal, puis vertical.
        for (int y = from - MARGIN + 2; y < to + MARGIN - 2; ++y) {
            const float *p = raw.row(y) + MARGIN, *u1 = raw.row(y - 1) + MARGIN, *u2 = raw.row(y - 2) + MARGIN, *d1 = raw.row(y + 1) + MARGIN, *d2 = raw.row(y + 2) + MARGIN;
            float *h = flat.row(y), *v = upright.row(y);
            const float even = color(0, y & 1) == 1 ? 1.f : -1.f;
            for (int x = 0; x < width; ++x) {
                // Positif quand le vert est mesuré ici, négatif quand il est deviné.
                const float sign = x & 1 ? -even : even;
                h[x] = sign * (p[x] - .5f * (p[x - 1] + p[x + 1]) - .25f * (2 * p[x] - p[x - 2] - p[x + 2]));
                v[x] = sign * (p[x] - .5f * (u1[x] + d1[x]) - .25f * (2 * p[x] - u2[x] - d2[x]));
            }
        }
        // Le bon sens est celui où cet écart varie le moins : chaque côté compte selon sa régularité.
        for (int y = from - 2; y < to + 2; ++y) {
            const float* p = raw.row(y) + MARGIN;
            float* s = split.row(y);
            const int first = color(0, y & 1) == 1 ? 1 : 0;
            for (int x = first; x < width; x += 2) {
                float west = 1e-7f, east = 1e-7f, north = 1e-7f, south = 1e-7f;
                for (int j = -LOOK; j <= LOOK; ++j) {
                    const float* h = flat.row(y + j);
                    for (int i = 0; i <= 3; ++i) {
                        const auto at = [&](int k) { return h[std::clamp(k, 0, width - 1)]; };
                        west += std::fabs(at(x - i - 1) - at(x - i + 1));
                        east += std::fabs(at(x + i - 1) - at(x + i + 1));
                    }
                }
                for (int i = 0; i <= 3; ++i) {
                    const float *a = upright.row(y - i - 1), *b = upright.row(y - i + 1), *c = upright.row(y + i - 1), *d = upright.row(y + i + 1);
                    for (int j = -LOOK; j <= LOOK; ++j) {
                        const int k = std::clamp(x + j, 0, width - 1);
                        north += std::fabs(a[k] - b[k]);
                        south += std::fabs(c[k] - d[k]);
                    }
                }
                const float w = 1 / square(west), e = 1 / square(east), n = 1 / square(north), z = 1 / square(south);
                const float* h = flat.row(y);
                const auto across = [&](int step) { return (h[x] + h[std::clamp(x + step, 0, width - 1)] + h[std::clamp(x + 2 * step, 0, width - 1)]) * (1.f / 3); };
                const auto along = [&](int step) { return (upright.row(y)[x] + upright.row(y + step)[x] + upright.row(y + 2 * step)[x]) * (1.f / 3); };
                s[x] = (w * across(-1) + e * across(1) + n * along(-1) + z * along(1)) / (w + e + n + z);
            }
            if (y >= from && y < to) {
                float* g = out.green.row(y);
                for (int x = 0; x < width; ++x) g[x] = ((x & 1) == first) ? std::max(p[x] + s[x], 0.f) : p[x];
            }
        }
        // Le rouge et le bleu suivent le vert : c'est leur écart, bien plus doux, qui s'interpole.
        for (int y = from; y < to; ++y) {
            const float *above = split.row(y - 1), *here = split.row(y), *below = split.row(y + 1), *g = out.green.row(y);
            const int first = color(0, y & 1) == 1 ? 1 : 0, own = color(first, y & 1), other = 2 - own;
            float* mine = own == 0 ? out.red.row(y) : out.blue.row(y);
            float* theirs = other == 0 ? out.red.row(y) : out.blue.row(y);
            const float* p = raw.row(y) + MARGIN;
            for (int x = 0; x < width; ++x) {
                const int l = x > 0 ? x - 1 : 1, r = x < width - 1 ? x + 1 : width - 2;
                if ((x & 1) == first) {
                    mine[x] = p[x];
                    theirs[x] = std::max(g[x] - .25f * (above[l] + above[r] + below[l] + below[r]), 0.f);
                } else {
                    mine[x] = std::max(g[x] - .5f * (here[l] + here[r]), 0.f);
                    theirs[x] = std::max(g[x] - .5f * (above[x] + below[x]), 0.f);
                }
            }
        }
    });
    return out;
}

}  // namespace fusion
