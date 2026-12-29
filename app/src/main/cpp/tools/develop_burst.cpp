// Développe une rafale depuis un ordinateur, pour juger le mode Auto sans téléphone.
//
// Usage : develop_burst rafale.txt sortie.ppm [non|auto|fort] [naturel|contraste] [seule|brute]
// « seule » ne garde que la référence ; « brute » la montre sans aucun traitement.
// rafale.txt : « largeur hauteur motif noir blanc shot read », puis les trois gains, les neuf valeurs de la matrice, et une
// ligne « pose fichier » par image RAW en 16 bits. La première est la référence.
#include <chrono>
#include <cstdio>
#include <cstring>
#include <fstream>
#include <iostream>
#include <string>

#include "../fusion/develop.h"

using namespace fusion;

namespace {

double now() { return std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now().time_since_epoch()).count(); }

/** Vide si le fichier manque ou s'arrête trop tôt. */
std::vector<uint16_t> read(const std::string& path, size_t count) {
    std::vector<uint16_t> pixels(count);
    std::ifstream file(path, std::ios::binary);
    if (!file.read(reinterpret_cast<char*>(pixels.data()), static_cast<std::streamsize>(count * 2))) pixels.clear();
    return pixels;
}

}  // namespace

int main(int count, char** words) {
    if (count < 3) return std::cerr << "Usage : develop_burst rafale.txt sortie.ppm [non|auto|fort] [naturel|contraste]\n", 1;
    std::ifstream list(words[1]);
    Sensor sensor{};
    Light light{};
    std::string pattern;
    list >> sensor.width >> sensor.height >> pattern >> sensor.black >> sensor.white >> sensor.shot >> sensor.read;
    for (int i = 0; i < 4; ++i) sensor.mosaic[i] = pattern[i] == 'R' ? 0 : pattern[i] == 'G' ? 1 : 2;
    for (float& gain : light.gains) list >> gain;
    for (float& value : light.matrix) list >> value;
    std::vector<std::vector<uint16_t>> images;
    std::vector<float> exposures;
    float exposure = 1;
    std::string path;
    while (list >> exposure >> path) {
        exposures.push_back(exposure);
        images.push_back(read(path, static_cast<size_t>(sensor.width) * sensor.height));
        if (images.back().empty()) return std::cerr << "Image illisible : " << path << "\n", 1;
    }
    Style style;
    if (count > 3) style.hdr = !std::strcmp(words[3], "non") ? Hdr::OFF : !std::strcmp(words[3], "fort") ? Hdr::STRONG : Hdr::AUTO;
    if (count > 4) style.look = !std::strcmp(words[4], "contraste") ? Look::CONTRASTED : Look::NATURAL;

    const std::string mode = count > 5 ? words[5] : "";
    if (!mode.empty()) images.resize(1), exposures.resize(1);

    const Crew crew;
    const double start = now();
    const Shot reference{images[0].data(), sensor.width, exposures[0]};
    const Pyramid base(reference, sensor, crew);
    Merger merger(reference, sensor, crew);
    for (size_t i = 1; i < images.size(); ++i) {
        const Shot shot{images[i].data(), sensor.width, exposures[i]};
        merger.add(shot, align(base, Pyramid(shot, sensor, crew), crew));
    }
    const Plane<float> merged = merger.finish(light.gains);
    const double assembled = now();
    Picture picture = demosaic(merged, sensor.mosaic, light, 1 / *std::min_element(exposures.begin(), exposures.end()), crew);
    const double colored = now();
    const float noise = merger.noise() > 0 ? merger.noise() : 1;
    if (mode != "brute") clean(picture, merger.weight(), Grain{sensor.shot * noise, sensor.read * noise}, crew);
    const double cleaned = now();
    std::vector<uint8_t> out(static_cast<size_t>(sensor.width) * sensor.height * 4);
    render(picture, light, style, out.data(), sensor.width * 4, crew);
    std::printf("%zu images, bruit ×%.2f ; assemblage %.0f ms, couleurs %.0f ms, bruit %.0f ms, rendu %.0f ms\n", images.size(), noise, assembled - start,
                colored - assembled, cleaned - colored, now() - cleaned);

    std::ofstream file(words[2], std::ios::binary);
    file << "P6\n" << sensor.width << " " << sensor.height << "\n255\n";
    for (size_t i = 0; i < out.size(); i += 4) file.write(reinterpret_cast<const char*>(&out[i]), 3);
    return 0;
}
