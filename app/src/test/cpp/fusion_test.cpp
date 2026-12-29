// Tests du moteur d'assemblage, sur l'ordinateur : des scènes calculées, dont on connaît la vérité.
#include <cstdio>
#include <random>
#include <stdexcept>
#include <string>

#include "fusion/photo.h"
#include "fusion/roll.h"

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

/**
 * Photographie [scene], une fonction (x, y, couleur) qui rend la lumière, comme le ferait le capteur.
 *
 * @param dim part de lumière que l'objectif perd dans les coins, et que le téléphone remonte avec son bruit.
 * @param read bruit du capteur dans le noir. Le noir est à zéro : la moitié sombre de ce bruit est coupée.
 */
template <typename Scene>
std::vector<uint16_t> shoot(Scene scene, float exposure, unsigned seed, int width = WIDTH, int height = HEIGHT, float dim = 0, float read = READ) {
    std::mt19937 random(seed);
    std::normal_distribution<float> bell;
    std::vector<uint16_t> raw(static_cast<size_t>(width) * height);
    for (int y = 0; y < height; ++y) {
        const Away away(width, height, y);
        for (int x = 0; x < width; ++x) {
            const float light = std::max(scene(static_cast<float>(x), static_cast<float>(y), RGGB[(y & 1) * 2 + (x & 1)]), 0.f) * exposure, lens = 1 - dim * away.at(x);
            const float seen = light + bell(random) * std::sqrt(SHOT * light * lens + read) / lens;
            raw[static_cast<size_t>(y) * width + x] = static_cast<uint16_t>(std::clamp(std::round(seen * WHITE), 0.f, WHITE));
        }
    }
    return raw;
}

/** Le bruit annoncé est trois fois trop fort, comme sur le Xperia : la rafale doit trouver le vrai. */
Sensor sensor(int width = WIDTH, int height = HEIGHT) { return {width, height, RGGB, 0, WHITE, {3 * SHOT, READ}}; }

using Images = std::vector<std::vector<uint16_t>>;

/** Assemble des images dont la première est la référence, sauf si [prefer] en dit plus. */
Negative merge(const Images& images, const std::vector<float>& exposures, int width = WIDTH, int height = HEIGHT, std::vector<float> prefer = {}, int hands = 4) {
    const Crew crew(hands);
    std::vector<Shot> shots(images.size());
    for (size_t i = 0; i < images.size(); ++i) shots[i] = {images[i].data(), width, exposures[i]};
    if (prefer.empty()) prefer.assign(images.size(), 0.f), prefer[0] = 1;
    return assemble(shots, prefer, sensor(width, height), PLAIN, crew);
}

/** Écart moyen entre l'image et la vraie scène, dans un rectangle. */
template <typename Scene>
std::pair<double, double> error(const Negative& image, Scene scene, int left, int top, int right, int bottom) {
    double sum = 0, squares = 0;
    int count = 0;
    for (int y = top; y < bottom; ++y) {
        for (int x = left; x < right; ++x, ++count) {
            const double gap = square(static_cast<float>(image.roots.row(y)[x]) / 65535) * image.limit - scene(static_cast<float>(x), static_cast<float>(y), RGGB[(y & 1) * 2 + (x & 1)]);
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
    Images images(8);
    for (unsigned i = 0; i < 8; ++i) images[i] = shoot(scene, 1, 10 + i);
    const Negative one = merge({images[0]}, {1}), all = merge(images, std::vector<float>(8, 1.f));
    const double noise1 = error(one, scene, 32, 32, WIDTH - 32, HEIGHT - 32).second;
    const auto [bias8, noise8] = error(all, scene, 32, 32, WIDTH - 32, HEIGHT - 32);
    check(noise8 < noise1 / 2.5, "bruit divisé par " + std::to_string(noise1 / noise8));
    check(std::fabs(bias8) < 5e-4, "sans changer la lumière : " + std::to_string(bias8));
    const float found = all.grain.noise.at(.2f) / (SHOT * .2f + READ);
    check(found > .85f && found < 1.2f, "bruit mesuré, comparé au vrai : " + std::to_string(found));
}

void follows_the_exposure() {
    std::puts("L'exposition automatique peut changer un peu pendant la rafale");
    const auto scene = [](float x, float y, int) { return .5f * fabric(x * .3f, y * .3f); };
    const Negative all = merge({shoot(scene, 1, 90), shoot(scene, .84f, 91), shoot(scene, 1.19f, 92), shoot(scene, .92f, 93)}, {1, .84f, 1.19f, .92f});
    const auto [bias, noise] = error(all, scene, 32, 32, WIDTH - 32, HEIGHT - 32);
    const double alone = error(merge({shoot(scene, 1, 90)}, {1}), scene, 32, 32, WIDTH - 32, HEIGHT - 32).second;
    check(std::fabs(bias) < 8e-4 && noise < alone / 1.7, "bruit divisé par " + std::to_string(alone / noise) + ", écart de lumière " + std::to_string(bias));
}

void cleans_the_corners() {
    std::puts("Les coins, plus bruités, profitent autant de la rafale que le centre");
    const auto scene = [](float x, float y, int) { return .3f * fabric(x * .3f, y * .3f); };
    Images images(8);
    for (unsigned i = 0; i < 8; ++i) images[i] = shoot(scene, 1, 100 + i, WIDTH, HEIGHT, .7f);
    const Negative one = merge({images[0]}, {1}), all = merge(images, std::vector<float>(8, 1.f));
    const double corner = error(one, scene, 8, 8, 88, 68).second / error(all, scene, 8, 8, 88, 68).second;
    check(corner > 2.4, "bruit d'un coin divisé par " + std::to_string(corner));
    check(all.grain.at(1) > 1.7f * all.grain.at(0), "hausse du bruit mesurée dans les coins : " + std::to_string(all.grain.at(1) / all.grain.at(0)));
}

void keeps_the_dark_dark() {
    std::puts("Dans l'ombre, le noir coupé du capteur n'éclaircit pas l'image");
    // Une moitié de l'image plus claire, pour mesurer le bruit, et une moitié plus sombre que lui.
    const auto scene = [](float x, float y, int) { return x < 320 ? .2f * fabric(x, y) : .002f; };
    Images images(8);
    for (unsigned i = 0; i < 8; ++i) images[i] = shoot(scene, 1, 140 + i, WIDTH, HEIGHT, 0, 1e-5f);
    double raw = 0;
    for (int y = 32; y < HEIGHT - 32; ++y) for (int x = 352; x < WIDTH - 32; ++x) raw += images[0][static_cast<size_t>(y) * WIDTH + x] / WHITE;
    raw = raw / ((HEIGHT - 64) * (WIDTH - 384.)) - .002;
    const double bias = error(merge(images, std::vector<float>(8, 1.f)), scene, 352, 32, WIDTH - 32, HEIGHT - 32).first;
    check(raw > 3e-4 && std::fabs(bias) < raw / 4, "une image seule est trop claire de " + std::to_string(raw * 1000) + " millièmes, la rafale de " + std::to_string(bias * 1000));
}

void picks_the_sharpest() {
    std::puts("La référence est la plus nette des images proches de l'appui");
    const auto still = [](float x, float y, int) { return .5f * fabric(x * 2, y * 2); };
    const auto shaken = [&](float x, float y, int c) {
        float sum = 0;
        for (int i = -4; i <= 4; ++i) sum += still(x + static_cast<float>(i), y, c);
        return sum / 9;
    };
    const Images images{shoot(still, 1, 110), shoot(shaken, 1, 111), shoot(still, 1, 112), shoot(shaken, 1, 113)};
    check(merge(images, {1, 1, 1, 1}, WIDTH, HEIGHT, {0, .9f, 1, .9f}).reference == 2, "la nette plutôt que les deux bougées");
    check(merge(images, {1, 1, 1, 1}, WIDTH, HEIGHT, {0, 1, 0, .9f}).reference == 1, "jamais une image trop vieille, même plus nette");
    const Negative all = merge(images, {1, 1, 1, 1}, WIDTH, HEIGHT, {0, .9f, 1, .9f});
    check(error(all, still, 32, 32, WIDTH - 32, HEIGHT - 32).second < error(merge({images[2]}, {1}), still, 32, 32, WIDTH - 32, HEIGHT - 32).second, "les images bougées ne lissent pas le détail");
}

void does_not_depend_on_the_cores() {
    std::puts("Le résultat ne dépend pas du nombre de cœurs");
    const auto scene = [](float x, float y, int c) { return y < 160 ? 1.4f + .2f * c : .3f * fabric(x, y); };
    const Images images{shoot(scene, 1, 120), shoot(scene, 1, 121), shoot(scene, .25f, 122)};
    std::vector<uint8_t> first;
    for (const int hands : {1, 2, 5}) {
        const Crew crew(hands);
        const Negative all = merge(images, {1, 1, .25f}, WIDTH, HEIGHT, {}, hands);
        std::vector<uint8_t> out(static_cast<size_t>(WIDTH) * HEIGHT * 4);
        develop(all, PLAIN, {}, Crop{0, 0, WIDTH, HEIGHT}, out.data(), WIDTH, HEIGHT, WIDTH * 4, crew);
        if (first.empty()) first = out;
        check(out == first, std::to_string(hands) + " cœur(s)");
    }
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
    Images images(6);
    for (int i = 0; i < 6; ++i) images[i] = shoot(with(i), 1, 30 + i);
    const Negative all = merge(images, std::vector<float>(6, 1.f)), one = merge({images[0]}, {1});
    const auto ghost = error(all, with(0), 180, 170, 460, 310).second, alone = error(one, with(0), 180, 170, 460, 310).second;
    check(ghost < alone * 1.05, "écart à la vraie scène : " + std::to_string(ghost) + ", et " + std::to_string(alone) + " avec une seule image");
}

void recovers_the_highlights() {
    std::puts("Deux poses courtes retrouvent un ciel saturé");
    const auto scene = [](float x, float y, int c) { return y < 220 ? (1.6f + .35f * c) * (.8f + .4f * fabric(x * .5f, y * .5f)) : .35f * fabric(x, y); };
    const Negative all = merge({shoot(scene, 1, 50), shoot(scene, 1, 51), shoot(scene, .25f, 52), shoot(scene, .25f, 53)}, {1, 1, .25f, .25f});
    const auto [bias, gap] = error(all, scene, 32, 32, WIDTH - 32, 200);
    check(std::fabs(bias) < .02 && gap < .08, "ciel deux fois plus clair que le blanc, écart " + std::to_string(gap));
    const auto ground = error(all, scene, 32, 240, WIDTH - 32, HEIGHT - 32).second;
    check(ground < .01, "le sol n'a pas changé, écart " + std::to_string(ground));
    // Une lampe, cinq EV au-dessus du blanc : il faut aller plus loin que la première pose courte.
    const auto lamp = [&](float x, float y, int c) { return square(x - 320) + square(y - 330) < 900 ? 14.f : scene(x, y, c); };
    const Negative deep = merge({shoot(lamp, 1, 54), shoot(lamp, .25f, 55), shoot(lamp, .05f, 56)}, {1, .25f, .05f});
    const auto [off, spread] = error(deep, lamp, 304, 314, 336, 346);
    check(std::fabs(off) < .4 && deep.limit > 19, "lampe quatorze fois plus claire que le blanc, écart " + std::to_string(spread));
}

void keeps_gray_gray() {
    std::puts("Un contour gris n'a pas de franges de couleur");
    const Crew crew(4);
    const auto scene = [](float x, float y, int) { return .12f + .5f * ramp(x * .8f + y * .6f, 400, 402.5f); };
    const auto raw = shoot(scene, 1, 60);
    const Picture picture = demosaic(merge({raw}, {1}), PLAIN, {0, 0, WIDTH, HEIGHT}, crew);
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

/** Une photo entière, ou la partie [crop], à la taille demandée. */
std::vector<uint8_t> print(const Negative& negative, const Style& style, const Crop& crop, int width, int height) {
    const Crew crew(4);
    std::vector<uint8_t> out(static_cast<size_t>(width) * height * 4);
    develop(negative, PLAIN, style, crop, out.data(), width, height, width * 4, crew);
    return out;
}

std::vector<uint8_t> photo(const Images& images, const std::vector<float>& exposures, const Style& style, int width = WIDTH, int height = HEIGHT) {
    return print(merge(images, exposures, width, height), style, {0, 0, width, height}, width, height);
}

std::array<int, 3> at(const std::vector<uint8_t>& image, int x, int y, int width = WIDTH) {
    const size_t i = (static_cast<size_t>(y) * width + x) * 4;
    return {image[i], image[i + 1], image[i + 2]};
}

void renders_faithful_tones() {
    std::puts("Le rendu garde un gris gris, un blanc blanc et un noir noir");
    const auto card = [](float x, float, int) { return x < 160 ? 0.f : x < 320 ? .13f : x < 480 ? .5f : 2.f; };
    for (const Hdr hdr : {Hdr::OFF, Hdr::AUTO, Hdr::STRONG}) {
        const auto out = photo({shoot(card, 1, 70)}, {1}, {hdr, Look::NATURAL});
        const auto black = at(out, 80, 240), gray = at(out, 240, 240), light = at(out, 400, 240), white = at(out, 560, 240);
        const std::string name = "HDR " + std::to_string(static_cast<int>(hdr)) + " : ";
        check(black[1] < 20 && gray[1] > 90 && gray[1] < 165 && light[1] > gray[1] + 30 && white[1] >= 250, name + std::to_string(black[1]) + ", " + std::to_string(gray[1]) + ", " + std::to_string(light[1]) + ", " + std::to_string(white[1]));
        check(std::abs(gray[0] - gray[1]) <= 3 && std::abs(gray[2] - gray[1]) <= 3, name + "gris neutre");
    }
    // Le milieu de cette image est le carton gris : il prend la clarté que montrait le viseur.
    const auto plain = [](float x, float y, int) { return .13f * (.7f + .6f * fabric(x, y)); };
    for (const float seen : {.25f, .45f, .7f}) {
        auto out = photo({shoot(plain, 1, 71)}, {1}, {Hdr::OFF, Look::NATURAL, seen});
        std::vector<int> greens;
        for (size_t i = 1; i < out.size(); i += 4) greens.push_back(out[i]);
        const int middle = rank(greens, .5);
        check(std::abs(middle - seen * 255) < 10, "clarté du viseur " + std::to_string(std::lround(seen * 255)) + ", de la photo " + std::to_string(middle));
    }
}

void keeps_the_snow_white() {
    std::puts("Une feuille blanche reste blanche, même en HDR");
    const auto sheet = [](float x, float y, int) { return x > 300 && x < 340 ? .05f : .5f * (.9f + .2f * fabric(x, y)); };
    for (const Hdr hdr : {Hdr::AUTO, Hdr::STRONG}) {
        const auto out = photo({shoot(sheet, 1, 72), shoot(sheet, 1, 73)}, {1, 1}, {hdr, Look::NATURAL, .85f});
        std::vector<int> greens;
        for (size_t i = 1; i < out.size(); i += 4) greens.push_back(out[i]);
        const int middle = rank(greens, .5);
        check(std::abs(middle - 217) < 16, "clarté du viseur 217, de la photo " + std::to_string(middle));
    }
}

void keeps_the_lamps_colored() {
    std::puts("Une lampe rouge reste rouge, une lampe blanche reste blanche");
    // Trop claires même pour la pose courte : le rouge y sature, mais pas le reste.
    const auto night = [](float x, float y, int c) {
        const auto lamp = [&](float left) { return square(x - left) + square(y - 240) < 1600; };
        return lamp(160) ? (c == 0 ? 9.f : c == 1 ? .5f : .25f) : lamp(480) ? 30.f : .03f * (1 + fabric(x, y));
    };
    const auto out = photo({shoot(night, 1, 85), shoot(night, 1, 86), shoot(night, .25f, 87)}, {1, 1, .25f}, {Hdr::AUTO, Look::NATURAL});
    const auto red = at(out, 160, 240), white = at(out, 480, 240);
    check(red[0] > 215 && red[1] < 140 && red[2] < 140, "rouge : " + std::to_string(red[0]) + ", " + std::to_string(red[1]) + ", " + std::to_string(red[2]));
    check(std::min({white[0], white[1], white[2]}) >= 250, "blanche : " + std::to_string(white[0]) + ", " + std::to_string(white[1]) + ", " + std::to_string(white[2]));
}

void opens_a_backlit_scene() {
    std::puts("En contre-jour, HDR éclaircit la pièce et garde le ciel");
    const auto room = [](float x, float y, int c) { return x > 220 && x < 420 && y > 120 && y < 300 ? (c == 2 ? 3.4f : c == 1 ? 2.5f : 1.9f) : .02f * (1 + fabric(x, y)); };
    const Images images{shoot(room, 1, 80), shoot(room, 1, 81), shoot(room, .2f, 82), shoot(room, .2f, 83)};
    const std::vector<float> exposures{1, 1, .2f, .2f};
    const auto off = photo(images, exposures, {Hdr::OFF, Look::NATURAL}), on = photo(images, exposures, {Hdr::AUTO, Look::NATURAL});
    check(at(on, 100, 400)[1] > at(off, 100, 400)[1] + 12, "pièce : " + std::to_string(at(off, 100, 400)[1]) + " devient " + std::to_string(at(on, 100, 400)[1]));
    const auto sky = at(on, 320, 210);
    check(sky[2] > sky[0] + 12 && sky[0] < 245, "le ciel reste bleu : " + std::to_string(sky[0]) + ", " + std::to_string(sky[1]) + ", " + std::to_string(sky[2]));
}

void enlarges_and_reduces() {
    std::puts("Au zoom comme en aperçu, la photo montre la même chose");
    const auto scene = [](float x, float y, int c) { return (.1f + .5f * ramp(std::sin(x * .05f) + std::sin(y * .04f), -.5f, .5f)) * (1 - .2f * c); };
    const Negative negative = merge({shoot(scene, 1, 130), shoot(scene, 1, 131)}, {1, 1});
    const Style style{Hdr::OFF, Look::NATURAL};
    const auto whole = print(negative, style, {0, 0, WIDTH, HEIGHT}, WIDTH, HEIGHT);
    // Un recadrage commence n'importe où, même au milieu d'un carré du motif.
    const auto part = print(negative, style, {161, 121, 320, 240}, 320, 240), zoomed = print(negative, style, {160, 120, 320, 240}, WIDTH, HEIGHT);
    const auto small = print(negative, style, {0, 0, WIDTH, HEIGHT}, 160, 120), odd = print(negative, style, {0, 0, WIDTH, HEIGHT}, 100, 75);
    // Un aperçu qui dépasse le bord de l'image, à partir d'une ligne et d'une colonne impaires.
    const auto edge = print(negative, style, {WIDTH - 201, HEIGHT - 151, 201, 151}, 40, 30);
    const auto last = at(edge, 39, 29, 40), corner = at(whole, WIDTH - 3, HEIGHT - 3);
    check(std::abs(last[0] - corner[0]) < 12 && std::abs(last[1] - corner[1]) < 12 && std::abs(last[2] - corner[2]) < 12, "le dernier pixel a la bonne lumière");
    int apart = 0, wide = 0, tiny = 0, strange = 0;
    for (int y = 24; y < 216; y += 6) {
        for (int x = 24; x < 296; x += 6) {
            const auto gap = [](const std::array<int, 3>& a, const std::array<int, 3>& b) { return std::max({std::abs(a[0] - b[0]), std::abs(a[1] - b[1]), std::abs(a[2] - b[2])}); };
            apart = std::max(apart, gap(at(part, x, y, 320), at(whole, x + 161, y + 121)));
            wide += gap(at(zoomed, 2 * x, 2 * y), at(whole, x + 160, y + 120)) > 24;
            tiny += gap(at(small, x / 2, y / 2, 160), at(whole, 2 * x + 1, 2 * y + 1)) > 24;
            strange += gap(at(odd, x / 3, y / 3, 100), at(whole, x * 32 / 15 + 3, y * 32 / 15 + 3)) > 24;
        }
    }
    check(apart <= 24, "un recadrage est la même image, à " + std::to_string(apart) + " près");
    check(wide < 30 && tiny < 30 && strange < 30, "points différents sur 1472 : agrandie " + std::to_string(wide) + ", réduite " + std::to_string(tiny) + ", taille quelconque " + std::to_string(strange));
}

/** Des taches au hasard, de deux tailles : aucun motif ne se répète, comme dans une vraie scène. */
float patches(float x, float y) {
    const auto layer = [&](float size, uint32_t salt) {
        const float u = x / size, v = y / size, left = std::floor(u), top = std::floor(v), a = ramp(u - left, 0, 1), b = ramp(v - top, 0, 1);
        const auto at = [&](float i, float j) {
            uint32_t h = (static_cast<uint32_t>(static_cast<int>(i)) * 374761393u + static_cast<uint32_t>(static_cast<int>(j)) * 668265263u) ^ salt;
            h = (h ^ (h >> 13)) * 1274126177u;
            return static_cast<float>((h ^ (h >> 16)) & 0xFFFF) / 65535;
        };
        return (at(left, top) * (1 - a) + at(left + 1, top) * a) * (1 - b) + (at(left, top + 1) * (1 - a) + at(left + 1, top + 1) * a) * b;
    };
    return .08f + .5f * layer(41, 7) + .4f * layer(13, 91);
}

/** L'endroit du viseur que montre un point du capteur : le chemin inverse, par essais successifs. */
std::array<float, 2> back(const Frame& frame, float a, float b) {
    float u = a / frame.scale, v = b / frame.scale;
    for (int i = 0; i < 12; ++i) {
        const auto [x, y] = frame.at(u, v);
        u += (a - x) / frame.scale, v += (b - y) / frame.scale;
    }
    return {u, v};
}

void follows_the_viewfinder() {
    std::puts("L'app retrouve dans l'image RAW ce que montre le viseur");
    const Crew crew(4);
    constexpr int SEEN_WIDTH = 320, SEEN_HEIGHT = 240;
    const float half = std::hypot(WIDTH * .5f, HEIGHT * .5f), small = std::hypot(SEEN_WIDTH * .5f, SEEN_HEIGHT * .5f);
    // La scène, en demi-diagonales du viseur : des taches, plus sombres à gauche.
    const auto scene = [](float u, float v) { return (.25f + .35f * ramp(u, -1, 1)) * patches(u * 420, v * 420); };
    struct Case {
        const char* name;
        Frame truth, guess;
    };
    for (const auto& [name, truth, guess] : {Case{"un léger recadrage", {.975f, .004f, -.003f, 0, 0}, {}}, Case{"un ultra grand-angle qui courbe les lignes", {.9f, 0, .006f, .12f, -.03f}, {}}, Case{"un zoom", {.5f, .01f, .008f, .02f, 0}, {.52f, 0, 0, .02f, 0}}}) {
        const auto light = [&, truth = truth](float x, float y, int) {
            const auto [u, v] = back(truth, (x + .5f - WIDTH * .5f) / half, (y + .5f - HEIGHT * .5f) / half);
            return scene(u, v);
        };
        const auto raw = shoot(light, 1, 150);
        // Le viseur a ses propres tons, plus contrastés, et un sujet y a déjà bougé.
        std::vector<uint8_t> view(static_cast<size_t>(SEEN_WIDTH) * SEEN_HEIGHT);
        for (int y = 0; y < SEEN_HEIGHT; ++y) {
            for (int x = 0; x < SEEN_WIDTH; ++x) {
                const float tone = std::pow(scene((x + .5f - SEEN_WIDTH * .5f) / small, (y + .5f - SEEN_HEIGHT * .5f) / small), .4f);
                view[static_cast<size_t>(y) * SEEN_WIDTH + x] = static_cast<uint8_t>(x > 200 && x < 250 && y > 60 && y < 130 ? 40 + (x * 7 + y * 13) % 90 : std::clamp(tone * 300 - 20, 0.f, 255.f));
            }
        }
        const Survey found = survey({raw.data(), WIDTH, 1}, sensor(), view.data(), SEEN_WIDTH, SEEN_HEIGHT, guess, crew);
        double worst = 0;
        for (int j = -6; j <= 6; ++j) {
            for (int i = -8; i <= 8; ++i) {
                const float u = .1f * static_cast<float>(i), v = .1f * static_cast<float>(j);
                const auto a = truth.at(u, v), b = found.frame.at(u, v);
                worst = std::max(worst, static_cast<double>(std::hypot(a[0] - b[0], a[1] - b[1]) * half));
            }
        }
        check(worst < 1.6 && found.trust > .3f, std::string(name) + " : au pire " + std::to_string(worst) + " pixel d'écart, confiance " + std::to_string(found.trust));

        // Et la photo montre la même chose que le viseur, lignes redressées.
        const Negative negative = merge({raw}, {1});
        std::vector<uint8_t> out(static_cast<size_t>(WIDTH) * HEIGHT * 4), straight(out.size());
        develop(negative, PLAIN, {Hdr::OFF, Look::NATURAL}, View{found.frame, .8f, .6f}, out.data(), WIDTH, HEIGHT, WIDTH * 4, crew);
        const auto wanted = shoot([&](float x, float y, int) { return scene((x + .5f - WIDTH * .5f) / half, (y + .5f - HEIGHT * .5f) / half); }, 1, 151);
        develop(merge({wanted}, {1}), PLAIN, {Hdr::OFF, Look::NATURAL}, Crop{0, 0, WIDTH, HEIGHT}, straight.data(), WIDTH, HEIGHT, WIDTH * 4, crew);
        double gap = 0;
        int count = 0;
        for (int y = 12; y < HEIGHT - 12; y += 3) for (int x = 12; x < WIDTH - 12; x += 3, ++count) gap += std::abs(at(out, x, y)[1] - at(straight, x, y)[1]);
        check(gap / count < 9, std::string(name) + " : écart moyen de la photo " + std::to_string(gap / count));
    }
    const std::vector<uint8_t> blank(static_cast<size_t>(SEEN_WIDTH) * SEEN_HEIGHT, 90);
    const auto wall = shoot([](float, float, int) { return .2f; }, 1, 152);
    const Survey nothing = survey({wall.data(), WIDTH, 1}, sensor(), blank.data(), SEEN_WIDTH, SEEN_HEIGHT, {.98f, 0, 0, .1f, 0}, crew);
    check(nothing.trust == 0 && nothing.frame.bend == .1f, "devant un mur uni, l'app garde ce qu'elle savait");
}

/** Écart entre deux images : moyenne, et le plus grand. */
std::pair<double, int> apart(const std::vector<uint8_t>& a, const std::vector<uint8_t>& b) {
    double total = 0;
    int worst = 0;
    for (size_t i = 0; i < a.size(); ++i) {
        const int gap = std::abs(a[i] - b[i]);
        total += gap, worst = std::max(worst, gap);
    }
    return {total / static_cast<double>(a.size()), worst};
}

void keeps_a_photo_for_later() {
    std::puts("Une photo se redéveloppe plus tard à partir de quelques octets");
    const Crew crew(4);
    const auto scene = [](float x, float y, int c) { return (.3f + .15f * c) * fabric(x, y) + (y < 120 ? 1.2f : 0.f); };
    const Negative whole = merge({shoot(scene, 1, 160), shoot(scene, 1, 161), shoot(scene, 1, 162), shoot(scene, .25f, 163)}, {1, 1, 1, .25f});
    const std::vector<uint8_t> bytes = pack(whole, crew);
    const Negative back = unpack(bytes.data(), bytes.size(), crew);
    const double bits = 8. * static_cast<double>(bytes.size()) / (WIDTH * HEIGHT);
    check(bits < 6.5, std::to_string(bits) + " bits par pixel, au lieu de 18");
    check(back.width() == WIDTH && back.height() == HEIGHT && back.mosaic == whole.mosaic && back.limit == whole.limit && back.reference == whole.reference && back.grain.noise.shot == whole.grain.noise.shot && back.grain.rise == whole.grain.rise, "la fiche est la même");
    bool weights = true;
    for (int y = 0; y < HEIGHT / 2; ++y) weights = weights && std::equal(whole.weight.row(y), whole.weight.row(y) + WIDTH / 2, back.weight.row(y), [](int a, int b) { return std::abs(a - b) <= 2; });
    check(weights, "le poids de chaque image aussi, au huitième près");
    for (const Style& style : {Style{Hdr::OFF, Look::NATURAL}, Style{Hdr::STRONG, Look::CONTRASTED}}) {
        const Crop all{0, 0, WIDTH, HEIGHT};
        const auto [mean, worst] = apart(print(whole, style, all, WIDTH, HEIGHT), print(back, style, all, WIDTH, HEIGHT));
        check(mean < .4 && worst < 12, "écart moyen " + std::to_string(mean) + ", au pire " + std::to_string(worst) + " sur 255");
    }

    // Un fichier coupé ou abîmé se refuse. Il ne fait jamais tomber l'app.
    int refused = 0, tried = 0;
    const auto refuses = [&](const std::vector<uint8_t>& wrong) {
        ++tried;
        try {
            unpack(wrong.data(), wrong.size(), crew);
        } catch (const std::invalid_argument&) {
            ++refused;
        }
    };
    for (const size_t length : {size_t{0}, size_t{12}, size_t{70}, bytes.size() / 2, bytes.size() - 1}) refuses({bytes.begin(), bytes.begin() + static_cast<std::ptrdiff_t>(length)});
    check(refused == tried, "coupé : refusé " + std::to_string(refused) + " fois sur " + std::to_string(tried));
    std::mt19937 random(17);
    for (int i = 0; i < 60; ++i) {
        std::vector<uint8_t> wrong = bytes;
        for (int n = 0; n < 4; ++n) wrong[random() % (i < 30 ? 200 : wrong.size())] = static_cast<uint8_t>(random());
        refuses(wrong);
    }
    check(true, "abîmé : relu ou refusé, sans rien casser");
}

void shows_a_single_image() {
    std::puts("L'image d'avant le traitement garde son bruit, à la clarté du viseur");
    const Crew crew(4);
    const auto scene = [](float x, float y, int) { return .1f + .05f * fabric(x * .2f, y * .2f); };
    const auto raw = shoot(scene, 1, 170, WIDTH, HEIGHT, 0, 4e-4f);
    const int width = WIDTH / 2, height = HEIGHT / 2;
    std::vector<uint8_t> before(static_cast<size_t>(width) * height * 4), after = before;
    glimpse({raw.data(), WIDTH, 1}, sensor(), PLAIN, .4f, {}, before.data(), width, height, width * 4, crew);
    develop(merge({raw}, {1}), PLAIN, {Hdr::OFF, Look::NATURAL, .4f}, View{}, after.data(), width, height, width * 4, crew);
    const auto grain = [&](const std::vector<uint8_t>& image) {
        double total = 0;
        for (int y = 20; y < height - 20; ++y) for (int x = 20; x < width - 20; ++x) total += std::abs(at(image, x, y, width)[1] - at(image, x + 1, y, width)[1]);
        return total / ((width - 40) * (height - 40));
    };
    check(grain(before) > 1.5 * grain(after), "bruit : " + std::to_string(grain(before)) + " avant, " + std::to_string(grain(after)) + " après nettoyage");
    std::vector<int> greens;
    for (size_t i = 1; i < before.size(); i += 4) greens.push_back(before[i]);
    check(std::abs(rank(greens, .5) - 102) < 10, "clarté du viseur 102, de l'image " + std::to_string(rank(greens, .5)));
}

void counts_the_images() {
    std::puts("L'assemblage dit où il en est, image par image");
    const Crew crew(4);
    const auto scene = [](float x, float y, int) { return .5f * fabric(x, y); };
    const Images images{shoot(scene, 1, 180), shoot(scene, 1, 181), shoot(scene, 1, 182)};
    std::vector<Shot> shots;
    for (const auto& image : images) shots.push_back({image.data(), WIDTH, 1});
    std::vector<int> told;
    assemble(shots, {1, 0, 0}, sensor(), PLAIN, crew, [&](int done) { told.push_back(done); });
    check(told == std::vector{1, 2, 3}, "trois images, comptées une à une");
}

/** Une image que le téléphone a développée : la même scène, à travers la courbe du sRGB, puis séparée en clarté et couleurs. */
struct Processed {
    std::vector<uint8_t> luma = std::vector<uint8_t>(static_cast<size_t>(WIDTH) * HEIGHT), colors = std::vector<uint8_t>(static_cast<size_t>(WIDTH) * HEIGHT / 2);

    /** La courbe à l'envers. */
    static const std::vector<float>& curve() {
        static const std::vector<float> all = [] {
            std::vector<float> light(Developed::LEVELS);
            for (int i = 0; i < Developed::LEVELS; ++i) {
                const float seen = std::min(static_cast<float>(i) / (16 * 255), 1.f);
                light[i] = seen <= .04045f ? seen / 12.92f : std::pow((seen + .055f) / 1.055f, 2.4f);
            }
            return light;
        }();
        return all;
    }

    Shot shot(float exposure) const { return {nullptr, 0, exposure, {luma.data(), colors.data(), colors.data() + 1, WIDTH, WIDTH, 2, curve().data()}}; }
};

/** Le bruit d'un pixel suit la lumière, comme celui du capteur. */
template <typename Scene>
Processed process(Scene scene, float exposure, unsigned seed) {
    std::mt19937 random(seed);
    std::normal_distribution<float> bell;
    Processed out;
    std::vector<std::array<float, 3>> seen(static_cast<size_t>(WIDTH) * HEIGHT);
    for (int y = 0; y < HEIGHT; ++y) {
        for (int x = 0; x < WIDTH; ++x) {
            std::array<float, 3>& pixel = seen[static_cast<size_t>(y) * WIDTH + x];
            for (int c = 0; c < 3; ++c) {
                const float light = std::max(scene(static_cast<float>(x), static_cast<float>(y), c), 0.f) * exposure, noisy = std::clamp(light + bell(random) * std::sqrt(SHOT * light + READ), 0.f, 1.f);
                pixel[c] = noisy <= .0031308f ? 12.92f * noisy : 1.055f * std::pow(noisy, 1 / 2.4f) - .055f;
            }
            out.luma[static_cast<size_t>(y) * WIDTH + x] = static_cast<uint8_t>(std::lround((.299f * pixel[0] + .587f * pixel[1] + .114f * pixel[2]) * 255));
        }
    }
    for (int y = 0; y < HEIGHT / 2; ++y) {
        for (int x = 0; x < WIDTH / 2; ++x) {
            float blue = 0, red = 0;
            for (int k = 0; k < 4; ++k) {
                const auto& [r, g, b] = seen[static_cast<size_t>(2 * y + (k >> 1)) * WIDTH + 2 * x + (k & 1)];
                const float gray = .299f * r + .587f * g + .114f * b;
                blue += (b - gray) / 1.772f, red += (r - gray) / 1.402f;
            }
            uint8_t* pair = &out.colors[static_cast<size_t>(y) * WIDTH + 2 * x];
            pair[0] = static_cast<uint8_t>(std::clamp(std::lround(blue * 63.75f + 128), 0L, 255L)), pair[1] = static_cast<uint8_t>(std::clamp(std::lround(red * 63.75f + 128), 0L, 255L));
        }
    }
    return out;
}

Negative merge(const std::vector<Processed>& images, const std::vector<float>& exposures) {
    const Crew crew(4);
    std::vector<Shot> shots;
    std::vector<float> prefer(images.size(), 0);
    for (size_t i = 0; i < images.size(); ++i) shots.push_back(images[i].shot(exposures[i]));
    prefer[0] = 1;
    return assemble(shots, prefer, {WIDTH, HEIGHT, RGGB, 0, 1, {SHOT, READ}}, PLAIN, crew);
}

void reads_what_the_phone_developed() {
    std::puts("Des images déjà développées s'assemblent comme des images RAW");
    const auto scene = [](float x, float y, int c) { return (.3f + .1f * c) * fabric(x * .5f, y * .5f); };
    std::vector<Processed> images;
    // Un nombre impair de pixels : chaque image se décale au pixel près, et non au carré.
    for (unsigned i = 0; i < 8; ++i) {
        const float dx = 3.f * i, dy = -static_cast<float>(i);
        images.push_back(process([&](float x, float y, int c) { return scene(x - dx, y - dy, c); }, 1, 200 + i));
    }
    const Negative one = merge({images[0]}, {1}), all = merge(images, std::vector<float>(8, 1.f));
    const auto [bias1, noise1] = error(one, scene, 32, 32, WIDTH - 64, HEIGHT - 32);
    const auto [bias8, noise8] = error(all, scene, 32, 32, WIDTH - 64, HEIGHT - 32);
    check(std::fabs(bias1) < 1e-3 && noise1 < .012, "une image seule, écart " + std::to_string(noise1) + ", lumière " + std::to_string(bias1));
    check(noise8 < noise1 / 2.2 && std::fabs(bias8) < 1e-3, "huit images qui bougent, bruit divisé par " + std::to_string(noise1 / noise8));

    const auto sky = [](float x, float y, int c) { return y < 220 ? (1.6f + .35f * c) * (.8f + .4f * fabric(x * .5f, y * .5f)) : .35f * fabric(x, y); };
    const Negative bright = merge({process(sky, 1, 210), process(sky, 1, 211), process(sky, .25f, 212), process(sky, .25f, 213)}, {1, 1, .25f, .25f});
    const auto [off, gap] = error(bright, sky, 32, 32, WIDTH - 32, 200);
    check(std::fabs(off) < .03 && gap < .1, "les poses courtes retrouvent le ciel, écart " + std::to_string(gap));

    std::vector<uint8_t> out(static_cast<size_t>(160) * 120 * 4);
    glimpse(images[0].shot(1), {WIDTH, HEIGHT, RGGB, 0, 1, {SHOT, READ}}, PLAIN, .4f, {}, out.data(), 160, 120, 160 * 4, Crew(4));
    std::vector<int> greens;
    for (size_t i = 1; i < out.size(); i += 4) greens.push_back(out[i]);
    check(std::abs(rank(greens, .5) - 102) < 10, "une image seule se montre, à la clarté du viseur : " + std::to_string(rank(greens, .5)));
}

void survives_anything() {
    std::puts("Aucune image ne fait tomber le moteur");
    for (const auto& [width, height] : {std::pair{130, 98}, std::pair{258, 166}, std::pair{66, 66}}) {
        const std::vector<uint16_t> dark(static_cast<size_t>(width) * height, 0), full(static_cast<size_t>(width) * height, 1023);
        std::vector<uint16_t> wild(dark.size());
        std::mt19937 random(9);
        for (auto& pixel : wild) pixel = static_cast<uint16_t>(random() & 1023);
        for (const auto& images : {std::vector{dark, dark}, std::vector{full, full}, std::vector{wild, dark}, std::vector{dark, wild}, std::vector{full, wild}}) {
            photo(images, {1, .25f}, {Hdr::STRONG, Look::CONTRASTED}, width, height);
        }
        const auto black = photo({dark, dark}, {1, 1}, {Hdr::AUTO, Look::NATURAL}, width, height), white = photo({full, full}, {1, 1}, {Hdr::AUTO, Look::NATURAL}, width, height);
        check(at(black, width / 2, height / 2, width)[1] < 12 && at(white, width / 2, height / 2, width)[1] > 248, std::to_string(width) + " × " + std::to_string(height) + " : noir, blanc et bruit pur");
    }
}

}  // namespace

int main() {
    finds_the_motion();
    follows_the_hand_where_nothing_shows();
    averages_the_noise();
    follows_the_exposure();
    cleans_the_corners();
    keeps_the_dark_dark();
    picks_the_sharpest();
    does_not_depend_on_the_cores();
    leaves_no_ghost();
    recovers_the_highlights();
    keeps_gray_gray();
    renders_faithful_tones();
    keeps_the_snow_white();
    keeps_the_lamps_colored();
    opens_a_backlit_scene();
    enlarges_and_reduces();
    follows_the_viewfinder();
    keeps_a_photo_for_later();
    shows_a_single_image();
    counts_the_images();
    reads_what_the_phone_developed();
    survives_anything();
    std::printf(failures ? "\n%d échec(s)\n" : "\nTout est bon.\n", failures);
    return failures ? 1 : 0;
}
