#include "photo.h"

#include "fast.h"

namespace fusion {
namespace {

/** Une image bien plus floue que la référence a bougé pendant la pose : elle lisserait le détail. */
constexpr double BLURRED = .55;

/**
 * Un capteur dont le noir est à zéro coupe la moitié sombre du bruit : dans l'ombre, la moyenne est trop claire, et la white
 * balance la rend violette. Voici de combien, quand le bruit vaut [spread] (loi normale coupée, à 1 % près).
 */
float excess(float light, float spread) { return .4f * spread * quickExp2(-3.32f * (light / spread - .4f)); }

/** Garde une image assemblée sur 16 bits : deux fois moins de mémoire, sans perte visible. */
Negative keep(const Plane<float>& image, const Merger& merger, const Sensor& sensor, float limit, int reference, const Crew& crew) {
    const int width = image.width(), height = image.height();
    Negative negative{sensor.mosaic, Plane<uint16_t>(width, height), Plane<uint8_t>(width / 2, height / 2), merger.grain(), limit, reference};
    const float scale = 1 / limit, spread = sensor.black > 0 ? 0 : std::sqrt(merger.grain().noise.read);
    crew.rows(height, [&](int from, int to) {
        std::vector<float> light(width), rise(width);
        for (int y = from; y < to; ++y) {
            std::copy_n(image.row(y), width, light.data());
            if (spread > 0) {
                merger.grain().line(width, height, y, rise.data());
                for (int x = 0; x < width; ++x) light[x] -= excess(light[x], spread * rise[x]);
            }
            uint16_t* q = negative.roots.row(y);
            for (int x = 0; x < width; ++x) q[x] = static_cast<uint16_t>(static_cast<int>(std::sqrt(std::clamp(light[x] * scale, 0.f, 1.f)) * 65535.f + .5f));
        }
    });
    crew.rows(negative.weight.height(), [&](int from, int to) {
        for (int y = from; y < to; ++y) {
            const float* w = merger.weight().row(y);
            uint8_t* q = negative.weight.row(y);
            for (int x = 0; x < negative.weight.width(); ++x) q[x] = static_cast<uint8_t>(std::clamp(w[x] * 16, 0.f, 255.f));
        }
    });
    return negative;
}

}  // namespace

Negative assemble(const std::vector<Shot>& shots, const std::vector<float>& prefer, const Sensor& sensor, const Light& light, const Crew& crew) {
    // Les images se comparent à une lumière commune, la plus forte : aucune n'y dépasse le blanc.
    const float most = std::max_element(shots.begin(), shots.end(), [](const Shot& a, const Shot& b) { return a.exposure < b.exposure; })->exposure;
    std::vector<Pyramid> looks;
    looks.reserve(shots.size());
    for (Shot shot : shots) {
        shot.exposure /= most;
        looks.emplace_back(shot, sensor, crew);
    }
    std::vector<double> sharpness(shots.size());
    int best = 0;
    for (size_t i = 0; i < shots.size(); ++i) {
        sharpness[i] = looks[i].sharpness();
        if (sharpness[i] * prefer[i] > sharpness[best] * prefer[best]) best = static_cast<int>(i);
    }

    const auto relative = [&](int i) {
        Shot shot = shots[i];
        shot.exposure /= shots[best].exposure;
        return shot;
    };
    std::vector<int> order;
    for (int i = 0; i < static_cast<int>(shots.size()); ++i) {
        if (i != best && (relative(i).brief() || sharpness[i] > BLURRED * sharpness[best])) order.push_back(i);
    }
    std::stable_sort(order.begin(), order.end(), [&](int a, int b) { return relative(a).brief() < relative(b).brief() || (relative(a).brief() && relative(b).brief() && shots[a].exposure > shots[b].exposure); });

    Merger merger(relative(best), sensor, crew);
    float limit = 1;
    for (const int i : order) {
        const Shot shot = relative(i);
        merger.add(shot, align(looks[best], looks[i], crew));
        limit = std::max(limit, 1 / shot.exposure);
    }
    return keep(merger.finish(light.gains), merger, sensor, limit, best, crew);
}

void develop(const Negative& negative, const Light& light, const Style& style, const Crop& crop, uint8_t* out, int width, int height, int stride, const Crew& crew) {
    const Noise& noise = negative.grain.noise;
    // Un aperçu part d'une image réduite : il est prêt en un clin d'œil, et ne montre pas moins.
    const int step = crop.width / (2 * width);
    Picture picture = step > 0 ? reduce(negative, light, crop, step, crew) : demosaic(negative, light, crop, crew);
    const float share = step > 0 ? 1.5f / static_cast<float>(step * step) : 1;
    clean(picture, remains(negative, crop, std::max(2 * step, 1), crew), {noise.shot * share, noise.read * share}, crew);
    const float side = static_cast<float>(std::max(2 * step, 1)), across = static_cast<float>(crop.width) / side / static_cast<float>(width), down = static_cast<float>(crop.height) / side / static_cast<float>(height);
    if (picture.width() != width || picture.height() != height) {
        for (Plane<float>* plane : picture.planes()) *plane = resize(*plane, width, height, across, down, crew);
    }
    render(picture, light, style, 1 / across, out, stride, crew);
}

}  // namespace fusion
