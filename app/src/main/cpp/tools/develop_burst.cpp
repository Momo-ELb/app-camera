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

#include "../fusion/photo.h"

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
    if (count < 3) return std::cerr << "Usage : develop_burst rafale.txt sortie.ppm [non|auto|fort] [naturel|contraste] [seule]\n", 1;
    std::ifstream list(words[1]);
    Sensor sensor{};
    Light light{};
    std::string pattern;
    list >> sensor.width >> sensor.height >> pattern >> sensor.black >> sensor.white >> sensor.noise.shot >> sensor.noise.read;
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

    if (count > 5 && !std::strcmp(words[5], "seule")) images.resize(1), exposures.resize(1);

    const Crew crew;
    std::vector<Shot> shots;
    shots.reserve(images.size());
    std::vector<float> prefer;
    for (size_t i = 0; i < images.size(); ++i) {
        shots.push_back({images[i].data(), sensor.width, exposures[i]});
        prefer.push_back(i == 0 ? 1.f : 0.f);
    }
    const double start = now();
    const Negative negative = assemble(shots, prefer, sensor, light, crew);
    const double assembled = now();
    std::vector<uint8_t> out(static_cast<size_t>(sensor.width) * sensor.height * 4);
    develop(negative, light, style, Crop{0, 0, sensor.width, sensor.height}, out.data(), sensor.width, sensor.height, sensor.width * 4, crew);
    const double developed = now();
    const Grain& grain = negative.grain;
    std::printf("%zu images ; bruit shot %.1e read %.1e, coins ×%.2f ; assemblage %.0f ms, développement %.0f ms\n", images.size(), grain.noise.shot, grain.noise.read,
                grain.at(1) / grain.at(0), assembled - start, developed - assembled);

    std::ofstream file(words[2], std::ios::binary);
    file << "P6\n" << sensor.width << " " << sensor.height << "\n255\n";
    for (size_t i = 0; i < out.size(); i += 4) file.write(reinterpret_cast<const char*>(&out[i]), 3);
    return 0;
}
