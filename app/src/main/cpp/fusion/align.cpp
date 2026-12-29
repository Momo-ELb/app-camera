#include <cstdlib>

#include "burst.h"

namespace fusion {
namespace {

constexpr int TILE = Motion::TILE;
constexpr float GRAY_WHITE = 16383.f;

/** Recherche autour de la meilleure prévision, en pixels de chaque niveau : du plus fin au plus réduit. */
constexpr int REACH[Pyramid::LEVELS] = {1, 2, 2, 8};

/** Un carreau dont l'écart ne grandit pas d'au moins cette part quand on le décale n'a rien à suivre : mur uni, ciel saturé. */
constexpr float FIRM = .12f;

/** Écart entre un carreau et sa place supposée dans l'autre image. */
inline int difference(const Plane<uint16_t>& a, int ax, int ay, const Plane<uint16_t>& b, int bx, int by) {
    int total = 0;
    for (int y = 0; y < TILE; ++y) {
        const uint16_t* p = a.row(ay + y) + ax;
        const uint16_t* q = b.row(by + y) + bx;
        for (int x = 0; x < TILE; ++x) total += std::abs(static_cast<int>(p[x]) - static_cast<int>(q[x]));
    }
    return total;
}

inline int tiles(int length) { return std::max(1, (length + TILE - 1) / TILE); }

/** Cherche chaque carreau d'un niveau, en partant de ce que le niveau plus réduit a trouvé. */
Motion refine(const Plane<uint16_t>& reference, const Plane<uint16_t>& other, const Motion& coarse, int reach, const Crew& crew) {
    const int width = reference.width(), height = reference.height();
    Motion found;
    found.columns = tiles(width);
    found.rows = tiles(height);
    found.shifts.resize(static_cast<size_t>(found.columns) * found.rows);
    crew.rows(found.rows, [&](int from, int to) {
        for (int row = from; row < to; ++row) {
            const int y = std::min(row * TILE, height - TILE);
            for (int column = 0; column < found.columns; ++column) {
                const int x = std::min(column * TILE, width - TILE);
                const auto fit = [&](int& dx, int& dy) {
                    dx = std::clamp(dx, -x, width - TILE - x);
                    dy = std::clamp(dy, -y, height - TILE - y);
                };
                int bestX = 0, bestY = 0, least = difference(reference, x, y, other, x, y);
                if (coarse.columns > 0) {
                    // Le carreau du dessus peut chevaucher deux mouvements : ses voisins proposent aussi le leur.
                    const int c = column / 2, r = row / 2, sideC = column % 2 ? c + 1 : c - 1, sideR = row % 2 ? r + 1 : r - 1;
                    for (auto [cc, rr] : {std::pair{c, r}, std::pair{sideC, r}, std::pair{c, sideR}}) {
                        const auto& guess = coarse.at(std::max(cc, 0), std::max(rr, 0));
                        int dx = static_cast<int>(guess[0]) * 2, dy = static_cast<int>(guess[1]) * 2;
                        fit(dx, dy);
                        const int cost = difference(reference, x, y, other, x + dx, y + dy);
                        if (cost < least) least = cost, bestX = dx, bestY = dy;
                    }
                }
                const int startX = bestX, startY = bestY;
                float lowest = static_cast<float>(least);
                for (int j = -reach; j <= reach; ++j) {
                    for (int i = -reach; i <= reach; ++i) {
                        int dx = startX + i, dy = startY + j;
                        fit(dx, dy);
                        // Sur un mur uni, tout se ressemble : on ne s'éloigne que si l'image le demande vraiment.
                        const float away = 1 + .02f * (std::abs(dx - startX) + std::abs(dy - startY));
                        const float cost = difference(reference, x, y, other, x + dx, y + dy) * away;
                        if (cost < lowest) lowest = cost, bestX = dx, bestY = dy;
                    }
                }
                found.shifts[static_cast<size_t>(row) * found.columns + column] = {static_cast<float>(bestX), static_cast<float>(bestY)};
            }
        }
    });
    return found;
}

/**
 * Le mouvement de la main déplace toute l'image d'un bloc : un glissement, une rotation, un peu de perspective. On le retrouve
 * sur les carreaux sûrs, et il dit où sont passés ceux qui n'ont rien à suivre.
 */
void settle(const Plane<uint16_t>& reference, const Plane<uint16_t>& other, Motion& motion, const Crew& crew) {
    struct Clue {
        float x, y, dx, dy, trust;
    };
    std::vector<Clue> clues(motion.shifts.size());
    crew.rows(motion.rows, [&](int from, int to) {
        for (int row = from; row < to; ++row) {
            const int y = std::min(row * TILE, reference.height() - TILE);
            for (int column = 0; column < motion.columns; ++column) {
                const int x = std::min(column * TILE, reference.width() - TILE);
                const size_t i = static_cast<size_t>(row) * motion.columns + column;
                const int dx = static_cast<int>(motion.shifts[i][0]), dy = static_cast<int>(motion.shifts[i][1]);
                const auto cost = [&](int ax, int ay) {
                    const int bx = std::clamp(x + dx + ax, 0, other.width() - TILE), by = std::clamp(y + dy + ay, 0, other.height() - TILE);
                    return static_cast<float>(difference(reference, x, y, other, bx, by));
                };
                // Le côté le plus plat décide : le long d'un trait, un carreau peut glisser sans que rien ne change.
                const float here = cost(0, 0) + 1, side = std::min(cost(-2, 0) + cost(2, 0), cost(0, -2) + cost(0, 2)) * .5f;
                // Entre deux positions, le vrai minimum : l'écart grandit en ligne droite de chaque côté.
                const auto between = [&](float before, float after) {
                    const float slope = std::max(before, after) - here;
                    return slope > 0 ? std::clamp((before - after) / (2 * slope), -.5f, .5f) : 0.f;
                };
                clues[i] = {static_cast<float>(x), static_cast<float>(y), dx + between(cost(-1, 0), cost(1, 0)), dy + between(cost(0, -1), cost(0, 1)), std::max(side / here - 1, 0.f)};
            }
        }
    });

    float px[3] = {0, 0, 0}, py[3] = {0, 0, 0};
    const float cx = reference.width() * .5f, cy = reference.height() * .5f, unit = 1 / cx;
    for (int turn = 0; turn < 12; ++turn) {
        // Moindres carrés pondérés : à chaque tour, les carreaux qui s'écartent du mouvement général comptent moins.
        const float wide = turn == 0 ? 1e6f : std::max(24.f / (1 << std::min(turn, 5)), 1.f);
        double a[3][3] = {}, bx[3] = {}, by[3] = {};
        for (const Clue& clue : clues) {
            if (clue.trust < FIRM) continue;
            const double u[3] = {1, (clue.x - cx) * unit, (clue.y - cy) * unit};
            const double ex = clue.dx - (px[0] + px[1] * u[1] + px[2] * u[2]), ey = clue.dy - (py[0] + py[1] * u[1] + py[2] * u[2]);
            const double w = std::min(clue.trust, 1.f) / (1 + (ex * ex + ey * ey) / (wide * wide));
            for (int i = 0; i < 3; ++i) {
                for (int j = 0; j < 3; ++j) a[i][j] += w * u[i] * u[j];
                bx[i] += w * u[i] * clue.dx;
                by[i] += w * u[i] * clue.dy;
            }
        }
        if (a[0][0] < 4) return;
        for (int i = 1; i < 3; ++i) a[i][i] += .02 * a[0][0];
        const double det = a[0][0] * (a[1][1] * a[2][2] - a[1][2] * a[2][1]) - a[0][1] * (a[1][0] * a[2][2] - a[1][2] * a[2][0]) + a[0][2] * (a[1][0] * a[2][1] - a[1][1] * a[2][0]);
        if (std::fabs(det) < 1e-9) return;
        const auto solve = [&](const double (&b)[3], float (&out)[3]) {
            for (int k = 0; k < 3; ++k) {
                double m[3][3];
                for (int i = 0; i < 3; ++i) for (int j = 0; j < 3; ++j) m[i][j] = j == k ? b[i] : a[i][j];
                out[k] = static_cast<float>((m[0][0] * (m[1][1] * m[2][2] - m[1][2] * m[2][1]) - m[0][1] * (m[1][0] * m[2][2] - m[1][2] * m[2][0]) + m[0][2] * (m[1][0] * m[2][1] - m[1][1] * m[2][0])) / det);
            }
        };
        solve(bx, px);
        solve(by, py);
    }
    for (size_t i = 0; i < clues.size(); ++i) {
        const Clue& clue = clues[i];
        const float u = (clue.x - cx) * unit, v = (clue.y - cy) * unit;
        const float dx = clue.trust >= FIRM ? clue.dx : px[0] + px[1] * u + px[2] * v, dy = clue.trust >= FIRM ? clue.dy : py[0] + py[1] * u + py[2] * v;
        motion.shifts[i] = {std::clamp(dx, -clue.x, reference.width() - TILE - clue.x), std::clamp(dy, -clue.y, reference.height() - TILE - clue.y)};
    }
}

}  // namespace

Pyramid::Pyramid(const Shot& shot, const Sensor& sensor, const Crew& crew) {
    levels_[0] = Plane<uint16_t>(sensor.width / 2, sensor.height / 2);
    const float scale = 1 / (4 * (sensor.white - sensor.black) * shot.exposure);
    // La racine carrée donne le même poids au bruit dans l'ombre et en pleine lumière.
    const auto gray = [](float light) { return static_cast<uint16_t>(std::sqrt(std::clamp(light, 0.f, 1.f)) * GRAY_WHITE); };
    const auto square = [&](const auto* start, int stride, const auto& light) {
        crew.rows(levels_[0].height(), [&](int from, int to) {
            for (int y = from; y < to; ++y) {
                const auto *top = start + static_cast<size_t>(2 * y) * stride, *bottom = top + stride;
                uint16_t* out = levels_[0].row(y);
                for (int x = 0; x < levels_[0].width(); ++x) out[x] = gray(light(top[2 * x], top[2 * x + 1], bottom[2 * x], bottom[2 * x + 1]));
            }
        });
    };
    if (const Developed& image = shot.ready; image.luma) {
        // La clarté suffit : elle a déjà toutes les couleurs.
        std::array<float, 256> curve{};
        for (int i = 0; i < 256; ++i) curve[i] = image.curve[16 * i] * scale;
        square(image.luma, image.stride, [&](uint8_t a, uint8_t b, uint8_t c, uint8_t d) { return curve[a] + curve[b] + curve[c] + curve[d]; });
    } else {
        const float black = 4 * sensor.black;
        square(shot.pixels, shot.stride, [&](uint16_t a, uint16_t b, uint16_t c, uint16_t d) { return (static_cast<float>(a + b + c + d) - black) * scale; });
    }
    for (int i = 1; i < LEVELS; ++i) {
        const Plane<uint16_t>& fine = levels_[i - 1];
        levels_[i] = Plane<uint16_t>(fine.width() / 2, fine.height() / 2);
        crew.rows(levels_[i].height(), [&](int from, int to) {
            for (int y = from; y < to; ++y) {
                const uint16_t* top = fine.row(2 * y);
                const uint16_t* bottom = fine.row(2 * y + 1);
                uint16_t* out = levels_[i].row(y);
                for (int x = 0; x < levels_[i].width(); ++x) out[x] = static_cast<uint16_t>((top[2 * x] + top[2 * x + 1] + bottom[2 * x] + bottom[2 * x + 1] + 2) >> 2);
            }
        });
    }
}

double Pyramid::sharpness() const {
    // Au milieu de l'image, sur une réduction : le bruit y compte peu.
    const Plane<uint16_t>& gray = levels_[1];
    double total = 0;
    for (int y = gray.height() / 5; y < gray.height() * 4 / 5; y += 2) {
        const uint16_t* above = gray.row(y - 1);
        const uint16_t* here = gray.row(y);
        const uint16_t* below = gray.row(y + 1);
        int64_t line = 0;
        for (int x = gray.width() / 5; x < gray.width() * 4 / 5; ++x) {
            const int edge = 4 * here[x] - here[x - 1] - here[x + 1] - above[x] - below[x];
            line += std::abs(edge);
        }
        total += static_cast<double>(line);
    }
    return total;
}

Motion align(const Pyramid& reference, const Pyramid& other, const Crew& crew) {
    Motion motion;
    for (int i = Pyramid::LEVELS - 1; i >= 0; --i) {
        // Une réduction plus petite qu'un carreau n'apprend rien.
        if (std::min(reference.level(i).width(), reference.level(i).height()) >= TILE) motion = refine(reference.level(i), other.level(i), motion, REACH[i], crew);
    }
    settle(reference.level(0), other.level(0), motion, crew);
    return motion;
}

}  // namespace fusion
