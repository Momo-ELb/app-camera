#include "photo.h"

#include "fast.h"
#include "reader.h"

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

Negative assemble(const std::vector<Shot>& shots, const std::vector<float>& prefer, const Sensor& sensor, const Light& light, const Crew& crew, const std::function<void(int)>& onImage) {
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
    // Une image écartée compte aussi : le total est celui de la rafale.
    int finished = static_cast<int>(shots.size() - order.size());
    if (onImage) onImage(finished);
    for (const int i : order) {
        const Shot shot = relative(i);
        merger.add(shot, align(looks[best], looks[i], crew));
        limit = std::max(limit, 1 / shot.exposure);
        if (onImage) onImage(++finished);
    }
    return keep(merger.finish(light.gains), merger, sensor, limit, best, crew);
}

namespace {

/** Les couleurs d'une partie de l'image, sans bruit. Un aperçu part d'une image réduite : il est prêt en un clin d'œil. */
Picture colors(const Negative& negative, const Light& light, const Style& style, const Crop& crop, int step, const Crew& crew) {
    const Noise& noise = negative.grain.noise;
    Picture picture = step > 0 ? reduce(negative, light, crop, step, crew) : demosaic(negative, light, crop, crew);
    if (style.noisy) return picture;
    const float share = step > 0 ? 1.5f / static_cast<float>(step * step) : 1;
    clean(picture, remains(negative, crop, std::max(2 * step, 1), crew), {noise.shot * share, noise.read * share}, crew);
    return picture;
}

/** Poids des quatre pixels autour d'un point (courbe de Catmull-Rom). */
std::array<float, 4> shares(float t) { return {t * (-.5f + t * (1 - .5f * t)), 1 + t * t * (-2.5f + 1.5f * t), t * (.5f + t * (2 - 1.5f * t)), t * t * (-.5f + .5f * t)}; }

/** Relit une image là où [where] le dit, pour chaque pixel du résultat. */
template <typename Where>
void redraw(Picture& picture, int width, int height, const Where& where, const Crew& crew) {
    /** Entre deux points calculés, la courbure est si faible qu'une droite suffit. */
    constexpr int SPAN = 16;
    Picture out{Plane<float>(width, height), Plane<float>(width, height), Plane<float>(width, height), picture.limit};
    const auto from_ = picture.planes(), to_ = out.planes();
    const int right = picture.width() - 1, bottom = picture.height() - 1;
    crew.rows(height, [&](int from, int to) {
        for (int y = from; y < to; ++y) {
            for (int start = 0; start < width; start += SPAN) {
                const auto a = where(start, y), b = where(start + SPAN, y);
                for (int i = 0; i < std::min(SPAN, width - start); ++i) {
                    const float k = static_cast<float>(i) / SPAN, sx = a[0] + (b[0] - a[0]) * k, sy = a[1] + (b[1] - a[1]) * k, left = std::floor(sx), top = std::floor(sy);
                    const auto across = shares(sx - left), down = shares(sy - top);
                    const int column = static_cast<int>(left), row = static_cast<int>(top);
                    std::array<int, 4> at{};
                    for (int n = 0; n < 4; ++n) at[n] = std::clamp(column + n - 1, 0, right);
                    for (size_t c = 0; c < 3; ++c) {
                        float total = 0;
                        for (int n = 0; n < 4; ++n) {
                            const float* p = from_[c]->row(std::clamp(row + n - 1, 0, bottom));
                            total += down[n] * (p[at[0]] * across[0] + p[at[1]] * across[1] + p[at[2]] * across[2] + p[at[3]] * across[3]);
                        }
                        to_[c]->row(y)[start + i] = std::max(total, 0.f);
                    }
                }
            }
        }
    });
    picture = std::move(out);
}

}  // namespace

void develop(const Negative& negative, const Light& light, const Style& style, const Crop& crop, uint8_t* out, int width, int height, int stride, const Crew& crew) {
    const int step = crop.width / (2 * width);
    Picture picture = colors(negative, light, style, crop, step, crew);
    const float side = static_cast<float>(std::max(2 * step, 1)), across = static_cast<float>(crop.width) / side / static_cast<float>(width), down = static_cast<float>(crop.height) / side / static_cast<float>(height);
    if (picture.width() != width || picture.height() != height) {
        for (Plane<float>* plane : picture.planes()) *plane = resize(*plane, width, height, across, down, crew);
    }
    render(picture, light, style, static_cast<float>(width) / static_cast<float>(crop.width), out, stride, crew);
}

void develop(const Negative& negative, const Light& light, const Style& style, const View& view, uint8_t* out, int width, int height, int stride, const Crew& crew) {
    const float middleX = .5f * static_cast<float>(negative.width()), middleY = .5f * static_cast<float>(negative.height()), far = std::hypot(middleX, middleY);
    // Où lire le pixel (x, y) de la photo, en pixels du capteur comptés depuis son bord.
    const auto edge = [&](float x, float y) -> std::array<float, 2> {
        const auto [a, b] = view.frame.at((2 * x / static_cast<float>(width) - 1) * view.width, (2 * y / static_cast<float>(height) - 1) * view.height);
        return {a * far + middleX, b * far + middleY};
    };
    float left = middleX, right = middleX, top = middleY, bottom = middleY;
    for (int i = 0; i <= 32; ++i) {
        const float x = static_cast<float>(width) * static_cast<float>(i) / 32, y = static_cast<float>(height) * static_cast<float>(i) / 32;
        for (const auto& [a, b] : {edge(x, 0), edge(x, static_cast<float>(height)), edge(0, y), edge(static_cast<float>(width), y)}) left = std::min(left, a), right = std::max(right, a), top = std::min(top, b), bottom = std::max(bottom, b);
    }
    const auto within = [](float x, int size) { return std::clamp(static_cast<int>(x), 0, size); };
    const bool plain = view.frame.bend == 0 && view.frame.curl == 0;
    // Quelques pixels de plus autour : la courbe qui relie les pixels en demande.
    const int margin = plain ? 0 : 4;
    Crop crop{within(left - static_cast<float>(margin) + .5f, negative.width() - 32), within(top - static_cast<float>(margin) + .5f, negative.height() - 32), 0, 0};
    crop.width = within(right + static_cast<float>(margin) + .5f, negative.width()) - crop.left, crop.height = within(bottom + static_cast<float>(margin) + .5f, negative.height()) - crop.top;
    if (plain) return develop(negative, light, style, crop, out, width, height, stride, crew);

    const int step = crop.width / (2 * width);
    Picture picture = colors(negative, light, style, crop, step, crew);
    const float side = static_cast<float>(std::max(2 * step, 1));
    redraw(picture, width, height, [&](int x, int y) -> std::array<float, 2> {
        const auto [a, b] = edge(static_cast<float>(x) + .5f, static_cast<float>(y) + .5f);
        return {(a - static_cast<float>(crop.left)) / side - .5f, (b - static_cast<float>(crop.top)) / side - .5f};
    }, crew);
    render(picture, light, style, static_cast<float>(width) / static_cast<float>(crop.width), out, stride, crew);
}

void glimpse(const Shot& shot, const Sensor& sensor, const Light& light, float seen, const View& view, uint8_t* out, int width, int height, int stride, const Crew& crew) {
    Negative alone{sensor.mosaic, Plane<uint16_t>(sensor.width, sensor.height), Plane<uint8_t>(sensor.width / 2, sensor.height / 2), {sensor.noise}};
    crew.rows(alone.weight.height(), [&](int from, int to) {
        const Reader reader(shot, sensor, nullptr);
        Line line(alone.weight.width());
        for (int y = from; y < to; ++y) {
            reader.line(y, line);
            for (int k = 0; k < 4; ++k) {
                const float* p = line.of(k);
                uint16_t* q = alone.roots.row(2 * y + (k >> 1)) + (k & 1);
                for (int x = 0; x < alone.weight.width(); ++x) q[2 * x] = static_cast<uint16_t>(static_cast<int>(std::sqrt(std::clamp(p[x], 0.f, 1.f)) * 65535.f + .5f));
            }
        }
    });
    for (int y = 0; y < alone.weight.height(); ++y) std::fill_n(alone.weight.row(y), alone.weight.width(), uint8_t{16});
    develop(alone, light, Style{Hdr::OFF, Look::NATURAL, seen, true}, view, out, width, height, stride, crew);
}

}  // namespace fusion
