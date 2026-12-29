// Tests du moteur d'assemblage, sur l'ordinateur : des scènes calculées, dont on connaît la vérité.
#include <cstdio>
#include <random>
#include <string>

#include "fusion/develop.h"

using namespace fusion;

namespace {

int failures = 0;

void check(bool ok, const std::string& what) {
    std::printf("%s %s\n", ok ? "  ok   " : "  ÉCHEC", what.c_str());
    if (!ok) ++failures;
}

constexpr int WIDTH = 640, HEIGHT = 480;
constexpr float WHITE = 1023;
constexpr float SHOT = 1.f / 6000, READ = 1e-7f;
const Mosaic RGGB{0, 1, 1, 2};
const Light PLAIN{{1, 1, 1}, {1, 0, 0, 0, 1, 0, 0, 0, 1}};

/** Une matière sans répétition : aucun déplacement ne ressemble à un autre. */
float fabric(float x, float y) {
    return .5f + .16f * std::sin(x * .071f + 1.3f * std::sin(y * .037f)) + .14f * std::sin(y * .083f + 1.7f * std::sin(x * .029f)) + .12f * std::sin((x + y) * .19f) * std::sin((x - 2 * y) * .057f);
}

/** Photographie [scene], une fonction (x, y, couleur) qui rend la lumière, comme le ferait le capteur. */
template <typename Scene>
std::vector<uint16_t> shoot(Scene scene, float exposure, unsigned seed, int width = WIDTH, int height = HEIGHT) {
    std::mt19937 random(seed);
    std::normal_distribution<float> bell;
    std::vector<uint16_t> raw(static_cast<size_t>(width) * height);
    for (int y = 0; y < height; ++y) {
        for (int x = 0; x < width; ++x) {
            const float light = std::max(scene(static_cast<float>(x), static_cast<float>(y), RGGB[(y & 1) * 2 + (x & 1)]), 0.f) * exposure;
            const float seen = light + bell(random) * std::sqrt(SHOT * light + READ);
            raw[static_cast<size_t>(y) * width + x] = static_cast<uint16_t>(std::clamp(std::round(seen * WHITE), 0.f, WHITE));
        }
    }
    return raw;
}

Sensor sensor(int width = WIDTH, int height = HEIGHT) { return {width, height, RGGB, 0, WHITE, SHOT, READ}; }

struct Merged {
    Plane<float> image;
    Plane<float> weight;
    float noise;
};

Merged merge(const std::vector<std::vector<uint16_t>>& images, const std::vector<float>& exposures, int width = WIDTH, int height = HEIGHT) {
    const Crew crew(4);
    const Sensor s = sensor(width, height);
    const Shot reference{images[0].data(), width, 1};
    const Pyramid base(reference, s, crew);
    Merger merger(reference, s, crew);
    for (size_t i = 1; i < images.size(); ++i) {
        const Shot shot{images[i].data(), width, exposures[i]};
        merger.add(shot, align(base, Pyramid(shot, s, crew), crew));
    }
    Plane<float> image = merger.finish(PLAIN.gains);
    Plane<float> weight(width / 2, height / 2);
    for (int y = 0; y < weight.height(); ++y) std::copy_n(merger.weight().row(y), weight.width(), weight.row(y));
    return {std::move(image), std::move(weight), merger.noise()};
}

/** Écart moyen entre l'image et la vraie scène, dans un rectangle. */
template <typename Scene>
std::pair<double, double> error(const Plane<float>& image, Scene scene, int left, int top, int right, int bottom) {
    double sum = 0, squares = 0;
    int count = 0;
    for (int y = top; y < bottom; ++y) {
        for (int x = left; x < right; ++x, ++count) {
            const double gap = image.row(y)[x] - scene(static_cast<float>(x), static_cast<float>(y), RGGB[(y & 1) * 2 + (x & 1)]);
            sum += gap, squares += gap * gap;
        }
    }
    return {sum / count, std::sqrt(squares / count)};
}

void finds_the_motion() {
    std::puts("L'alignement retrouve le mouvement de la main");
    const Crew crew(4);
    const auto scene = [](float x, float y, int) { return .6f * fabric(x, y); };
    const float dx = 22, dy = -14;
    const auto here = shoot(scene, 1, 1), there = shoot([&](float x, float y, int c) { return scene(x - dx, y - dy, c); }, 1, 2);
    const Sensor s = sensor();
    const Motion motion = align(Pyramid({here.data(), WIDTH, 1}, s, crew), Pyramid({there.data(), WIDTH, 1}, s, crew), crew);
    int right = 0, total = 0;
    for (int row = 2; row < motion.rows - 2; ++row) {
        for (int column = 2; column < motion.columns - 2; ++column, ++total) {
            right += std::fabs(motion.at(column, row)[0] - dx / 2) < .3f && std::fabs(motion.at(column, row)[1] - dy / 2) < .3f;
        }
    }
    check(right > total * .97, "22 pixels à droite, 14 en haut : " + std::to_string(right) + " carreaux sur " + std::to_string(total));
}

void follows_the_hand_where_nothing_shows() {
    std::puts("Un ciel saturé suit le mouvement du reste de l'image");
    const Crew crew(4);
    const auto scene = [](float x, float y, int) { return y < 200 ? 3.f : .5f * fabric(x, y); };
    const auto here = shoot(scene, 1, 3), there = shoot([&](float x, float y, int c) { return scene(x + 12, y, c); }, .25f, 4);
    const Sensor s = sensor();
    const Motion motion = align(Pyramid({here.data(), WIDTH, 1}, s, crew), Pyramid({there.data(), WIDTH, .25f}, s, crew), crew);
    const auto& sky = motion.at(8, 2);
    check(std::fabs(sky[0] + 6) < .6f && std::fabs(sky[1]) < .6f, "le ciel va à " + std::to_string(sky[0]) + ", " + std::to_string(sky[1]));
}

void averages_the_noise() {
    std::puts("Huit images ont presque trois fois moins de bruit qu'une");
    const auto scene = [](float x, float y, int c) { return (.25f + .1f * c) * fabric(x * .3f, y * .3f); };
    std::vector<std::vector<uint16_t>> images(8);
    for (unsigned i = 0; i < 8; ++i) images[i] = shoot(scene, 1, 10 + i);
    const Merged one = merge({images[0]}, {1}), all = merge(images, std::vector<float>(8, 1.f));
    const auto [bias1, noise1] = error(one.image, scene, 32, 32, WIDTH - 32, HEIGHT - 32);
    const auto [bias8, noise8] = error(all.image, scene, 32, 32, WIDTH - 32, HEIGHT - 32);
    check(noise8 < noise1 / 2.5, "bruit divisé par " + std::to_string(noise1 / noise8));
    check(std::fabs(bias8) < 5e-4, "sans changer la lumière : " + std::to_string(bias8));
    check(all.noise > .85f && all.noise < 1.2f, "bruit mesuré, comparé au vrai : " + std::to_string(all.noise));
}

void leaves_no_ghost() {
    std::puts("Un sujet qui traverse l'image ne laisse pas de traces");
    const auto scene = [](float x, float y, int) { return .4f * fabric(x, y); };
    const auto with = [&](int i) {
        return [=](float x, float y, int c) {
            const float left = 200 + 34.f * i;
            return x >= left && x < left + 60 && y >= 180 && y < 300 ? .75f - .2f * fabric(x - left, y * 2) : scene(x, y, c);
        };
    };
    std::vector<std::vector<uint16_t>> images(6);
    for (int i = 0; i < 6; ++i) images[i] = shoot(with(i), 1, 30 + i);
    const Merged all = merge(images, std::vector<float>(6, 1.f));
    const Merged one = merge({images[0]}, {1});
    const auto ghost = error(all.image, with(0), 180, 170, 460, 310).second, alone = error(one.image, with(0), 180, 170, 460, 310).second;
    check(ghost < alone * 1.05, "écart à la vraie scène : " + std::to_string(ghost) + ", et " + std::to_string(alone) + " avec une seule image");
}

void recovers_the_highlights() {
    std::puts("Deux poses courtes retrouvent un ciel saturé");
    const auto scene = [](float x, float y, int c) { return y < 220 ? (1.6f + .35f * c) * (.8f + .4f * fabric(x * .5f, y * .5f)) : .35f * fabric(x, y); };
    const Merged all = merge({shoot(scene, 1, 50), shoot(scene, 1, 51), shoot(scene, .25f, 52), shoot(scene, .25f, 53)}, {1, 1, .25f, .25f});
    const auto [bias, gap] = error(all.image, scene, 32, 32, WIDTH - 32, 200);
    check(std::fabs(bias) < .02 && gap < .08, "ciel deux fois plus clair que le blanc, écart " + std::to_string(gap));
    const auto ground = error(all.image, scene, 32, 240, WIDTH - 32, HEIGHT - 32).second;
    check(ground < .01, "le sol n'a pas changé, écart " + std::to_string(ground));
}

void keeps_gray_gray() {
    std::puts("Un contour gris n'a pas de franges de couleur");
    const Crew crew(4);
    const auto scene = [](float x, float y, int) { return .12f + .5f * ramp(x * .8f + y * .6f, 400, 402.5f); };
    const auto raw = shoot(scene, 1, 60);
    const Merged one = merge({raw}, {1});
    const Picture picture = demosaic(one.image, RGGB, PLAIN, 1, crew);
    double worst = 0;
    for (int y = 16; y < HEIGHT - 16; ++y) {
        for (int x = 16; x < WIDTH - 16; ++x) {
            double red = 0, green = 0, blue = 0;
            for (int j = -1; j <= 1; ++j) for (int i = -1; i <= 1; ++i) red += picture.red.row(y + j)[x + i], green += picture.green.row(y + j)[x + i], blue += picture.blue.row(y + j)[x + i];
            worst = std::max({worst, std::fabs(red - green) / 9, std::fabs(blue - green) / 9});
        }
    }
    check(worst < .045, "plus grande frange : " + std::to_string(worst));
}

std::vector<uint8_t> develop(const std::vector<std::vector<uint16_t>>& images, const std::vector<float>& exposures, const Style& style, int width = WIDTH, int height = HEIGHT) {
    const Crew crew(4);
    const Merged all = merge(images, exposures, width, height);
    Picture picture = demosaic(all.image, RGGB, PLAIN, 1 / *std::min_element(exposures.begin(), exposures.end()), crew);
    clean(picture, all.weight, {SHOT, READ}, crew);
    std::vector<uint8_t> out(static_cast<size_t>(width) * height * 4);
    render(picture, PLAIN, style, out.data(), width * 4, crew);
    return out;
}

std::array<int, 3> at(const std::vector<uint8_t>& image, int x, int y, int width = WIDTH) {
    const size_t i = (static_cast<size_t>(y) * width + x) * 4;
    return {image[i], image[i + 1], image[i + 2]};
}

void renders_faithful_tones() {
    std::puts("Le rendu garde un gris gris, un blanc blanc et un noir noir");
    const auto card = [](float x, float, int) { return x < 160 ? 0.f : x < 320 ? .13f : x < 480 ? .5f : 2.f; };
    for (const Hdr hdr : {Hdr::OFF, Hdr::AUTO, Hdr::STRONG}) {
        const auto out = develop({shoot(card, 1, 70)}, {1}, {hdr, Look::NATURAL, 0});
        const auto black = at(out, 80, 240), gray = at(out, 240, 240), light = at(out, 400, 240), white = at(out, 560, 240);
        const std::string name = "HDR " + std::to_string(static_cast<int>(hdr)) + " : ";
        check(black[1] < 20 && gray[1] > 90 && gray[1] < 165 && light[1] > gray[1] + 30 && white[1] >= 250, name + std::to_string(black[1]) + ", " + std::to_string(gray[1]) + ", " + std::to_string(light[1]) + ", " + std::to_string(white[1]));
        check(std::abs(gray[0] - gray[1]) <= 3 && std::abs(gray[2] - gray[1]) <= 3, name + "gris neutre");
    }
    const auto darker = develop({shoot(card, 1, 71)}, {1}, {Hdr::OFF, Look::NATURAL, -1}), brighter = develop({shoot(card, 1, 71)}, {1}, {Hdr::OFF, Look::NATURAL, 1});
    check(at(darker, 240, 240)[1] + 30 < at(brighter, 240, 240)[1], "la correction d'exposition éclaircit");
}

void opens_a_backlit_scene() {
    std::puts("En contre-jour, HDR éclaircit la pièce et garde le ciel");
    const auto room = [](float x, float y, int c) { return x > 220 && x < 420 && y > 120 && y < 300 ? (c == 2 ? 3.4f : c == 1 ? 2.5f : 1.9f) : .02f * (1 + fabric(x, y)); };
    const std::vector<std::vector<uint16_t>> images{shoot(room, 1, 80), shoot(room, 1, 81), shoot(room, .2f, 82), shoot(room, .2f, 83)};
    const std::vector<float> exposures{1, 1, .2f, .2f};
    const auto off = develop(images, exposures, {Hdr::OFF, Look::NATURAL, 0}), on = develop(images, exposures, {Hdr::AUTO, Look::NATURAL, 0});
    check(at(on, 100, 400)[1] > at(off, 100, 400)[1] + 15, "pièce : " + std::to_string(at(off, 100, 400)[1]) + " devient " + std::to_string(at(on, 100, 400)[1]));
    const auto sky = at(on, 320, 210);
    check(sky[2] > sky[0] + 12 && sky[0] < 245, "le ciel reste bleu : " + std::to_string(sky[0]) + ", " + std::to_string(sky[1]) + ", " + std::to_string(sky[2]));
}

void survives_anything() {
    std::puts("Aucune image ne fait tomber le moteur");
    for (const auto& [width, height] : {std::pair{130, 98}, std::pair{258, 166}, std::pair{66, 66}}) {
        const std::vector<uint16_t> dark(static_cast<size_t>(width) * height, 0), full(static_cast<size_t>(width) * height, 1023);
        std::vector<uint16_t> wild(dark.size());
        std::mt19937 random(9);
        for (auto& pixel : wild) pixel = static_cast<uint16_t>(random() & 1023);
        for (const auto& images : {std::vector{dark, dark}, std::vector{full, full}, std::vector{wild, dark}, std::vector{dark, wild}, std::vector{full, wild}}) {
            develop(images, {1, .25f}, {Hdr::STRONG, Look::CONTRASTED, 0}, width, height);
        }
        const auto black = develop({dark, dark}, {1, 1}, {Hdr::AUTO, Look::NATURAL, 0}, width, height), white = develop({full, full}, {1, 1}, {Hdr::AUTO, Look::NATURAL, 0}, width, height);
        check(at(black, width / 2, height / 2, width)[1] < 12 && at(white, width / 2, height / 2, width)[1] > 248, std::to_string(width) + " × " + std::to_string(height) + " : noir, blanc et bruit pur");
    }
}

}  // namespace

int main() {
    finds_the_motion();
    follows_the_hand_where_nothing_shows();
    averages_the_noise();
    leaves_no_ghost();
    recovers_the_highlights();
    keeps_gray_gray();
    renders_faithful_tones();
    opens_a_backlit_scene();
    survives_anything();
    std::printf(failures ? "\n%d échec(s)\n" : "\nTout est bon.\n", failures);
    return failures ? 1 : 0;
}
