#include "reader.h"

namespace fusion {
namespace {

/** Une fenêtre sans mouvement donne 1 en moyenne ; ce rang bas ignore les bords mal superposés. */
constexpr double QUIET_RANK = .35;
constexpr float QUIET_VALUE = .95f;

/** Une part de l'image regardée : une fenêtre toutes les six colonnes, une ligne sur vingt-quatre. */
constexpr int ACROSS = 6;
constexpr int DOWN = 24;

/** Paquets de fenêtres, du plus sombre au plus clair. */
constexpr int GROUPS = 10;

/** Fenêtres qu'il faut pour croire une mesure : d'un paquet, puis d'un anneau, qui ne fait que corriger. */
constexpr size_t FEW = 40;
constexpr size_t FEWER = 12;

/** Au-delà, un pixel commence à saturer : il varie moins qu'il ne devrait. */
constexpr float CLEAR = .7f;

struct Window {
    float light, gap;
    int ring;
};

std::vector<Window> look(const Shot& reference, const Shot& other, const Motion& motion, const Sensor& sensor) {
    const int cells = sensor.width / 2, rows = sensor.height / 2;
    const Reader here(reference, sensor, nullptr), there(other, sensor, &motion);
    // La différence de deux images porte le bruit des deux.
    const float both = 1 / (1 + 1 / other.exposure), top = CLEAR / std::max(other.exposure, 1.f);
    std::vector<Window> seen;
    Line r(cells), o(cells);
    std::vector<float> gaps(cells), lights(cells);
    for (int y = HALF + 6; y < rows - HALF; y += DOWN) {
        std::fill(gaps.begin(), gaps.end(), 0.f);
        std::fill(lights.begin(), lights.end(), 0.f);
        for (int j = y - HALF; j <= y + HALF; ++j) {
            here.line(j, r);
            there.line(j, o);
            for (int k = 0; k < 4; ++k) {
                const float *p = r.of(k), *q = o.of(k);
                for (int x = 0; x < cells; ++x) gaps[x] += square(p[x] - q[x]), lights[x] += p[x] + q[x];
            }
        }
        const Away away(cells, rows, y);
        for (int x = HALF; x < cells - HALF; x += ACROSS) {
            float gap = 0, light = 0;
            for (int i = x - HALF; i <= x + HALF; ++i) gap += gaps[i], light += lights[i];
            light *= 1.f / (8 * WINDOW * WINDOW);
            if (light < top) seen.push_back({light, gap * both * (1.f / (4 * WINDOW * WINDOW)), std::min(static_cast<int>(away.at(x) * Grain::RINGS), Grain::RINGS - 1)});
        }
    }
    return seen;
}

/** La droite qui explique le mieux la variance de chaque paquet, chacun comptant autant que les autres. */
Noise fit(const std::vector<std::array<float, 2>>& points, const Noise& usual) {
    double aa = 0, ab = 0, bb = 0, a = 0, b = 0, scale = 0;
    for (const auto& [light, variance] : points) {
        const double u = light / variance, v = 1 / variance;
        aa += u * u, ab += u * v, bb += v * v, a += u, b += v;
        scale += variance / usual.at(light);
    }
    scale /= static_cast<double>(points.size());
    const double det = aa * bb - ab * ab;
    double shot = scale * usual.shot, read = scale * usual.read;
    // Une image à la lumière égale partout ne dit pas lequel des deux bruits domine : on garde leur rapport habituel.
    if (det > .02 * aa * bb) {
        shot = (a * bb - b * ab) / det, read = (b * aa - a * ab) / det;
        if (read < 0) shot = a / aa, read = 0;
        if (shot < 0) shot = 0, read = b / bb;
    }
    return {static_cast<float>(shot), static_cast<float>(std::max(read, 1e-9))};
}

}  // namespace

Grain measure(const Shot& reference, const Shot& other, const Motion& motion, const Sensor& sensor) {
    std::vector<Window> seen = look(reference, other, motion, sensor);
    std::vector<Window> middle;
    std::copy_if(seen.begin(), seen.end(), std::back_inserter(middle), [](const Window& w) { return w.ring < 3; });
    std::sort(middle.begin(), middle.end(), [](const Window& a, const Window& b) { return a.light < b.light; });

    Grain grain{sensor.noise, {1, 1, 1, 1, 1, 1}};
    if (middle.size() < FEW) return grain;
    std::vector<std::array<float, 2>> points;
    const size_t size = std::max(middle.size() / GROUPS, FEW);
    for (size_t from = 0; from + size <= middle.size(); from += size) {
        std::vector<float> gaps(size);
        for (size_t i = 0; i < size; ++i) gaps[i] = middle[from + i].gap;
        points.push_back({middle[from + size / 2].light, std::max(rank(gaps, QUIET_RANK) / QUIET_VALUE, 1e-9f)});
    }
    grain.noise = fit(points, sensor.noise);
    // Tout près du noir, un capteur au noir à zéro coupe la moitié du bruit : ces paquets-là en montrent trop peu.
    const auto dark = [&] { return 2 * std::sqrt(grain.noise.read); };
    for (int turn = 0; turn < 2; ++turn) {
        const auto clear = std::find_if(points.begin(), points.end(), [&](const std::array<float, 2>& point) { return point[0] > dark(); });
        if (points.end() - clear < 3) break;
        points.erase(points.begin(), clear);
        grain.noise = fit(points, sensor.noise);
    }

    // Le bruit ne baisse jamais en s'éloignant du centre.
    float highest = .7f;
    for (int ring = 0; ring < Grain::RINGS; ++ring) {
        std::vector<float> shares;
        for (const Window& w : seen) if (w.ring == ring && w.light > dark()) shares.push_back(w.gap / grain.noise.at(w.light));
        if (shares.size() >= FEWER) highest = std::clamp(rank(shares, QUIET_RANK) / QUIET_VALUE, highest, 6.f);
        grain.rise[ring] = highest;
    }
    return grain;
}

}  // namespace fusion
