#include "frame.h"

#include "filters.h"

namespace fusion {
namespace {

constexpr int TILE = 24;
constexpr int STEP = 16;

/** Largeur du voisinage qui sert à comparer deux images aux tons différents : celle du viseur a déjà ses contrastes. */
constexpr int AROUND = 7;

/**
 * Recherche autour de la prévision, en pixels du viseur, à chaque tour. Le premier n'accroche que le milieu d'un ultra
 * grand-angle : ses bords sont trop loin de leur place. Les suivants s'en approchent.
 */
constexpr int REACH[] = {9, 9, 9, 4, 2};

constexpr int PARAMETERS = 5;

/** Un pas de chaque paramètre qui déplace les coins d'environ un pixel. */
constexpr float NUDGE = 1e-3f;

/** Confiance dans la prévision : faible, mais au zoom la courbure ne se voit plus, et l'ancienne valeur est alors la bonne. */
constexpr double FAITH = 1e-6;

/** Retire la lumière et le contraste de chaque endroit : il ne reste que les formes. */
Plane<float> shapes(const Plane<float>& image, const Crew& crew) {
    const int width = image.width(), height = image.height();
    Plane<float> mean(width, height), square_(width, height), out(width, height);
    std::transform(image.row(0), image.row(0) + static_cast<size_t>(width) * height, out.row(0), square);
    blur(image, mean, AROUND, crew);
    blur(out, square_, AROUND, crew);
    for (int y = 0; y < height; ++y) {
        const float *i = image.row(y), *m = mean.row(y), *s = square_.row(y);
        for (int x = 0; x < width; ++x) out.row(y)[x] = (i[x] - m[x]) / std::sqrt(std::max(s[x] - m[x] * m[x], 0.f) + 4.f);
    }
    return out;
}

/** L'image RAW en gris, telle que le viseur la montrerait. */
Plane<float> warp(const Plane<uint16_t>& gray, const Frame& frame, int width, int height, const Crew& crew) {
    Plane<float> out(width, height);
    const float half = .5f * std::hypot(static_cast<float>(width), static_cast<float>(height)), far = .5f * std::hypot(static_cast<float>(gray.width()), static_cast<float>(gray.height()));
    crew.rows(height, [&](int from, int to) {
        for (int y = from; y < to; ++y) {
            for (int x = 0; x < width; ++x) {
                const auto [a, b] = frame.at((static_cast<float>(x) + .5f - .5f * static_cast<float>(width)) / half, (static_cast<float>(y) + .5f - .5f * static_cast<float>(height)) / half);
                const float px = std::clamp(a * far + .5f * static_cast<float>(gray.width()) - .5f, 0.f, static_cast<float>(gray.width() - 2)), py = std::clamp(b * far + .5f * static_cast<float>(gray.height()) - .5f, 0.f, static_cast<float>(gray.height() - 2));
                const int left = static_cast<int>(px), top = static_cast<int>(py);
                const float u = px - static_cast<float>(left), v = py - static_cast<float>(top);
                const uint16_t *p = gray.row(top) + left, *q = gray.row(top + 1) + left;
                // De 0 à 255, comme le viseur.
                out.row(y)[x] = ((static_cast<float>(p[0]) * (1 - u) + static_cast<float>(p[1]) * u) * (1 - v) + (static_cast<float>(q[0]) * (1 - u) + static_cast<float>(q[1]) * u) * v) * (255.f / 16383);
            }
        }
    });
    return out;
}

struct Match {
    /** Un point du viseur, et l'endroit de l'image du capteur qui lui correspond. */
    float u, v, a, b, weight;
};

/** Cherche chaque carreau du viseur dans l'image RAW redressée. */
std::vector<Match> compare(const Plane<float>& view, const Plane<float>& raw, const Frame& frame, int reach, const Crew& crew) {
    const int width = view.width(), height = view.height(), columns = (width - TILE - 2 * reach) / STEP + 1, rows = (height - TILE - 2 * reach) / STEP + 1;
    if (columns < 1 || rows < 1) return {};
    std::vector<Match> all(static_cast<size_t>(columns) * rows);
    const float half = .5f * std::hypot(static_cast<float>(width), static_cast<float>(height));
    const int side = 2 * reach + 1;
    crew.rows(rows, [&](int from, int to) {
        std::vector<float> costs(static_cast<size_t>(side) * side);
        for (int row = from; row < to; ++row) {
            for (int column = 0; column < columns; ++column) {
                const int left = reach + column * STEP, top = reach + row * STEP;
                float energy = 0;
                for (int y = 0; y < TILE; ++y) for (int x = 0; x < TILE; ++x) energy += square(view.row(top + y)[left + x]);
                size_t best = 0;
                float mean = 0;
                for (int dy = -reach; dy <= reach; ++dy) {
                    for (int dx = -reach; dx <= reach; ++dx) {
                        float cost = 0;
                        for (int y = 0; y < TILE; ++y) {
                            const float *p = view.row(top + y) + left, *q = raw.row(top + y + dy) + left + dx;
                            for (int x = 0; x < TILE; ++x) cost += square(p[x] - q[x]);
                        }
                        const size_t i = static_cast<size_t>(dy + reach) * side + dx + reach;
                        costs[i] = cost, mean += cost;
                        if (cost < costs[best]) best = i;
                    }
                }
                const int bx = static_cast<int>(best) % side, by = static_cast<int>(best) / side;
                Match& match = all[static_cast<size_t>(row) * columns + column];
                match = {};
                // Au bord de la recherche, ou sans creux net, le carreau n'apprend rien.
                const float least = costs[best];
                mean /= static_cast<float>(costs.size());
                if (bx == 0 || by == 0 || bx == side - 1 || by == side - 1 || energy < .15f * TILE * TILE || least > .5f * mean) continue;
                const auto between = [&](float before, float after) { return std::clamp(.5f * (before - after) / std::max(before + after - 2 * least, 1e-6f), -.5f, .5f); };
                const float dx = static_cast<float>(bx - reach) + between(costs[best - 1], costs[best + 1]), dy = static_cast<float>(by - reach) + between(costs[best - side], costs[best + side]);
                const float u = (static_cast<float>(left) + .5f * TILE - .5f * static_cast<float>(width)) / half, v = (static_cast<float>(top) + .5f * TILE - .5f * static_cast<float>(height)) / half;
                const auto [a, b] = frame.at(u + dx / half, v + dy / half);
                match = {u, v, a, b, 1 - least / (.5f * mean)};
            }
        }
    });
    std::erase_if(all, [](const Match& m) { return m.weight <= 0; });
    return all;
}

std::array<float, PARAMETERS> values(const Frame& f) { return {f.scale, f.x, f.y, f.bend, f.curl}; }
Frame frame(const std::array<float, PARAMETERS>& p) { return {p[0], p[1], p[2], p[3], p[4]}; }

/** Résout un petit système symétrique. @return false s'il n'a pas de solution sûre. */
bool solve(double (&a)[PARAMETERS][PARAMETERS + 1]) {
    for (int i = 0; i < PARAMETERS; ++i) {
        int pivot = i;
        for (int j = i + 1; j < PARAMETERS; ++j) if (std::fabs(a[j][i]) > std::fabs(a[pivot][i])) pivot = j;
        if (std::fabs(a[pivot][i]) < 1e-12) return false;
        std::swap(a[i], a[pivot]);
        for (int j = 0; j < PARAMETERS; ++j) {
            if (j == i) continue;
            const double k = a[j][i] / a[i][i];
            for (int c = i; c <= PARAMETERS; ++c) a[j][c] -= k * a[i][c];
        }
    }
    for (int i = 0; i < PARAMETERS; ++i) a[i][PARAMETERS] /= a[i][i];
    return true;
}

/** Le cadre qui explique le mieux les carreaux retrouvés. Ceux qui s'en écartent, un sujet qui bouge, comptent de moins en moins. */
Frame fit(const std::vector<Match>& matches, const Frame& start, const Frame& guess) {
    auto now = values(start);
    const auto prior = values(guess);
    for (int turn = 0; turn < 8; ++turn) {
        double a[PARAMETERS][PARAMETERS + 1] = {};
        const Frame here = frame(now);
        const float wide = turn < 2 ? .02f : .003f;
        std::array<Frame, PARAMETERS> moved;
        for (int i = 0; i < PARAMETERS; ++i) {
            auto next = now;
            next[i] += NUDGE;
            moved[i] = frame(next);
        }
        double total = 0;
        for (const Match& m : matches) {
            const auto [x, y] = here.at(m.u, m.v);
            const double ex = m.a - x, ey = m.b - y, w = m.weight / (1 + (ex * ex + ey * ey) / (wide * wide));
            double jx[PARAMETERS], jy[PARAMETERS];
            for (int i = 0; i < PARAMETERS; ++i) {
                const auto [mx, my] = moved[i].at(m.u, m.v);
                jx[i] = (mx - x) / NUDGE, jy[i] = (my - y) / NUDGE;
            }
            for (int i = 0; i < PARAMETERS; ++i) {
                for (int j = 0; j < PARAMETERS; ++j) a[i][j] += w * (jx[i] * jx[j] + jy[i] * jy[j]);
                a[i][PARAMETERS] += w * (jx[i] * ex + jy[i] * ey);
            }
            total += w;
        }
        for (int i = 0; i < PARAMETERS; ++i) a[i][i] += FAITH * total, a[i][PARAMETERS] += FAITH * total * (prior[i] - now[i]);
        if (!solve(a)) return here;
        for (int i = 0; i < PARAMETERS; ++i) now[i] += static_cast<float>(a[i][PARAMETERS]);
    }
    return frame(now);
}

}  // namespace

Survey survey(const Shot& shot, const Sensor& sensor, const uint8_t* view, int width, int height, const Frame& guess, const Crew& crew) {
    const Pyramid pyramid(shot, sensor, crew);
    // La réduction la plus proche de la taille du viseur, sans être plus petite.
    int level = 0;
    while (level < Pyramid::LEVELS - 1 && static_cast<float>(pyramid.level(level + 1).width()) * guess.scale >= static_cast<float>(width)) ++level;
    Plane<float> seen(width, height);
    for (int y = 0; y < height; ++y) for (int x = 0; x < width; ++x) seen.row(y)[x] = static_cast<float>(view[static_cast<size_t>(y) * width + x]);
    const Plane<float> wanted = shapes(seen, crew);

    Survey found{guess, 0};
    for (const int reach : REACH) {
        const auto matches = compare(wanted, shapes(warp(pyramid.level(level), found.frame, width, height, crew), crew), found.frame, reach, crew);
        const int most = ((width - TILE - 2 * reach) / STEP + 1) * ((height - TILE - 2 * reach) / STEP + 1);
        if (matches.size() < 8) return {guess, 0};
        found.frame = fit(matches, found.frame, guess);
        int sure = 0;
        for (const Match& m : matches) {
            const auto [a, b] = found.frame.at(m.u, m.v);
            sure += std::hypot(a - m.a, b - m.b) < .004f;
        }
        found.trust = static_cast<float>(sure) / static_cast<float>(most);
    }
    return found;
}

}  // namespace fusion
