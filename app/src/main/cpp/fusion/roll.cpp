#include "roll.h"

#include <atomic>
#include <bit>
#include <cstring>
#include <stdexcept>

namespace fusion {
namespace {

constexpr uint32_t MAGIC = 0x3147454E;  // « NEG1 »

/** Lignes d'une bande. Chacune se lit sans les autres : tous les cœurs y travaillent. */
constexpr int STRIP = 64;

/** Pixels qui partagent la même largeur de code. */
constexpr int GROUP = 16;

/** Au-delà de tant de zéros, une surprise s'écrit en toutes lettres. */
constexpr int LONGEST = 20;
constexpr int WHOLE = 17, WIDTH_BITS = 4;

/** Part du bruit que vaut l'arrondi. */
constexpr float FINE = 1.f / 3;
constexpr int COARSEST = 160;

/** Le poids des images règle seulement le nettoyage : un quart d'image près lui suffit. */
constexpr int QUARTER = 4;

/** Taille au-delà de laquelle un fichier abîmé ferait réserver une mémoire absurde. */
constexpr int LARGEST = 20'000;

struct Header {
    uint32_t magic;
    int32_t width, height;
    std::array<int32_t, 4> mosaic;
    float limit;
    int32_t reference;
    float shot, read;
    std::array<float, Grain::RINGS> rise;
    /** Pas de l'arrondi. */
    int32_t step;
};

int strips(int height) { return (height + STRIP - 1) / STRIP; }

class Writer {
public:
    /** @param bits au plus 32 à la fois. */
    void put(uint32_t value, int bits) {
        held_ = held_ << bits | value, count_ += bits;
        while (count_ >= 8) count_ -= 8, bytes.push_back(static_cast<uint8_t>(held_ >> count_));
    }
    void end() {
        if (count_ > 0) put(0, 8 - count_);
    }
    std::vector<uint8_t> bytes;

private:
    uint64_t held_ = 0;
    int count_ = 0;
};

/** Lit des zéros après la fin : l'appelant vérifie avec [spent] qu'il n'en a pas eu besoin. */
class Reader {
public:
    Reader(const uint8_t* bytes, size_t size) : next_(bytes), end_(bytes + size) {}

    uint32_t take(int bits) {
        if (bits == 0) return 0;
        fill();
        const auto value = static_cast<uint32_t>(held_ >> (64 - bits));
        skip(bits);
        return value;
    }

    /** Compte les zéros jusqu'au prochain un, et le passe. */
    int zeros() {
        fill();
        const int count = std::countl_zero(held_);
        if (count > LONGEST) throw std::invalid_argument("négatif abîmé");
        skip(count + 1);
        return count;
    }

    /** Il a fallu plus de bits qu'il n'y en avait. */
    bool spent() const { return over_ > count_ / 8; }

private:
    void skip(int bits) { held_ <<= bits, count_ -= bits; }
    void fill() {
        while (count_ <= 56) {
            if (next_ < end_) {
                held_ |= static_cast<uint64_t>(*next_++) << (56 - count_);
            } else {
                ++over_;
            }
            count_ += 8;
        }
    }
    const uint8_t *next_, *end_;
    uint64_t held_ = 0;
    int count_ = 0, over_ = 0;
};

/**
 * Écrit une bande. Chaque pixel est deviné d'après ses voisins de gauche et du dessus, [gap] pixels plus loin : ceux de la même couleur.
 * Seul l'écart est écrit, sur le peu de bits qu'il demande (code de Rice).
 */
std::vector<uint8_t> squeeze(const std::vector<uint16_t>& rows, int width, int gap) {
    Writer out;
    out.bytes.reserve(rows.size());
    const int height = static_cast<int>(rows.size()) / width;
    std::vector<uint32_t> gaps(width);
    for (int y = 0; y < height; ++y) {
        const uint16_t* q = rows.data() + static_cast<size_t>(y) * width;
        const uint16_t* above = y >= gap ? q - static_cast<size_t>(gap) * width : nullptr;
        for (int x = 0; x < width; ++x) {
            const int left = x >= gap ? q[x - gap] : above ? above[x] : 0, top = above ? above[x] : left, apart = q[x] - ((left + top + 1) >> 1);
            gaps[x] = static_cast<uint32_t>(apart) << 1 ^ static_cast<uint32_t>(apart >> 31);
        }
        for (int from = 0; from < width; from += GROUP) {
            const int to = std::min(from + GROUP, width);
            uint32_t sum = 0;
            for (int x = from; x < to; ++x) sum += gaps[x];
            const int bits = std::min(static_cast<int>(std::bit_width(sum * 11 >> 8)), 15);
            out.put(static_cast<uint32_t>(bits), WIDTH_BITS);
            for (int x = from; x < to; ++x) {
                const auto high = static_cast<int>(std::min<uint32_t>(gaps[x] >> bits, LONGEST));
                out.put(1, high + 1);
                if (high < LONGEST) out.put(gaps[x] & ((1u << bits) - 1), bits);
                else out.put(gaps[x], WHOLE);
            }
        }
    }
    out.end();
    return std::move(out.bytes);
}

/** Le chemin inverse. */
void restore(const uint8_t* bytes, size_t size, std::vector<uint16_t>& rows, int width, int gap) {
    Reader in(bytes, size);
    const int height = static_cast<int>(rows.size()) / width;
    for (int y = 0; y < height; ++y) {
        uint16_t* q = rows.data() + static_cast<size_t>(y) * width;
        const uint16_t* above = y >= gap ? q - static_cast<size_t>(gap) * width : nullptr;
        for (int from = 0; from < width; from += GROUP) {
            const int to = std::min(from + GROUP, width), bits = static_cast<int>(in.take(WIDTH_BITS));
            for (int x = from; x < to; ++x) {
                const int high = in.zeros();
                const uint32_t code = high < LONGEST ? static_cast<uint32_t>(high) << bits | in.take(bits) : in.take(WHOLE);
                const int apart = static_cast<int>(code >> 1) ^ -static_cast<int>(code & 1);
                const int left = x >= gap ? q[x - gap] : above ? above[x] : 0, top = above ? above[x] : left;
                q[x] = static_cast<uint16_t>(((left + top + 1) >> 1) + apart);
            }
        }
        if (in.spent()) throw std::invalid_argument("négatif incomplet");
    }
}

/** L'arrondi suit le bruit : plus fin, il ne garderait que du hasard. */
int fineness(const Negative& negative) {
    double images = 0;
    for (int y = 0; y < negative.weight.height(); y += 8) for (int x = 0; x < negative.weight.width(); x += 8) images = std::max<double>(images, negative.weight.row(y)[x]);
    const double noise = .5 * std::sqrt(negative.grain.noise.shot / std::max(images / 16, 1.) / negative.limit);
    return std::clamp(static_cast<int>(noise * 65535 * FINE), 1, COARSEST);
}

template <typename T>
void add(std::vector<uint8_t>& out, const T& value) {
    const size_t at = out.size();
    out.resize(at + sizeof(T));
    std::memcpy(out.data() + at, &value, sizeof(T));
}

/** Bandes d'un plan, à travailler chacune de son côté. @param work reçoit le rang de la bande, sa première et sa dernière ligne. */
template <typename Work>
void each(int height, const Crew& crew, const Work& work) {
    crew.rows(strips(height), [&](int from, int to) {
        for (int i = from; i < to; ++i) work(i, i * STRIP, std::min((i + 1) * STRIP, height));
    }, 1);
}

}  // namespace

std::vector<uint8_t> pack(const Negative& negative, const Crew& crew) {
    const int width = negative.width(), height = negative.height(), half = negative.weight.width(), low = negative.weight.height();
    const Header header{MAGIC, width, height, negative.mosaic, negative.limit, negative.reference, negative.grain.noise.shot, negative.grain.noise.read, negative.grain.rise, fineness(negative)};
    std::vector<std::vector<uint8_t>> parts(strips(height) + strips(low));
    const float share = 1.f / static_cast<float>(header.step);
    each(height, crew, [&](int i, int from, int to) {
        std::vector<uint16_t> rows(static_cast<size_t>(to - from) * width);
        for (int y = from; y < to; ++y) {
            const uint16_t* in = negative.roots.row(y);
            uint16_t* q = rows.data() + static_cast<size_t>(y - from) * width;
            for (int x = 0; x < width; ++x) q[x] = static_cast<uint16_t>(static_cast<int>(static_cast<float>(in[x]) * share + .5f));
        }
        parts[i] = squeeze(rows, width, 2);
    });
    each(low, crew, [&](int i, int from, int to) {
        std::vector<uint16_t> rows(negative.weight.row(from), negative.weight.row(from) + static_cast<size_t>(to - from) * half);
        for (uint16_t& weight : rows) weight = static_cast<uint16_t>((weight + QUARTER / 2) / QUARTER);
        parts[strips(height) + i] = squeeze(rows, half, 1);
    });

    std::vector<uint8_t> out;
    add(out, header);
    size_t total = out.size() + parts.size() * sizeof(uint32_t);
    for (const auto& part : parts) add(out, static_cast<uint32_t>(part.size())), total += part.size();
    out.reserve(total);
    for (const auto& part : parts) out.insert(out.end(), part.begin(), part.end());
    return out;
}

Negative unpack(const uint8_t* bytes, size_t size, const Crew& crew) {
    Header header{};
    if (size < sizeof(header)) throw std::invalid_argument("négatif incomplet");
    std::memcpy(&header, bytes, sizeof(header));
    const int width = header.width, height = header.height;
    const bool colors = std::ranges::all_of(header.mosaic, [](int color) { return color >= 0 && color <= 2; });
    if (header.magic != MAGIC || width < 2 || height < 2 || width > LARGEST || height > LARGEST || header.step < 1 || header.step > COARSEST || !colors || !(header.limit >= 1)) throw std::invalid_argument("ce n'est pas un négatif");
    const int half = width / 2, low = height / 2;
    std::vector<size_t> at{sizeof(header) + (static_cast<size_t>(strips(height)) + strips(low)) * sizeof(uint32_t)};
    if (size < at[0]) throw std::invalid_argument("négatif incomplet");
    for (int i = 0; i < strips(height) + strips(low); ++i) {
        uint32_t length = 0;
        std::memcpy(&length, bytes + sizeof(header) + i * sizeof(length), sizeof(length));
        at.push_back(at.back() + length);
    }
    if (at.back() > size) throw std::invalid_argument("négatif incomplet");

    Negative negative{header.mosaic, Plane<uint16_t>(width, height), Plane<uint8_t>(half, low), {{header.shot, header.read}, header.rise}, header.limit, header.reference};
    // Une exception ne passe pas d'un fil à l'autre : la première bande abîmée se note, et se dit à la fin.
    std::atomic<bool> broken = false;
    const auto guarded = [&](const auto& work) {
        try {
            work();
        } catch (const std::invalid_argument&) {
            broken = true;
        }
    };
    each(height, crew, [&](int i, int from, int to) {
        guarded([&] {
            std::vector<uint16_t> rows(static_cast<size_t>(to - from) * width);
            restore(bytes + at[i], at[i + 1] - at[i], rows, width, 2);
            for (int y = from; y < to; ++y) {
                const uint16_t* q = rows.data() + static_cast<size_t>(y - from) * width;
                uint16_t* out = negative.roots.row(y);
                for (int x = 0; x < width; ++x) out[x] = static_cast<uint16_t>(std::min(static_cast<int>(q[x]) * header.step, 65535));
            }
        });
    });
    each(low, crew, [&](int i, int from, int to) {
        guarded([&] {
            const int part = strips(height) + i;
            std::vector<uint16_t> rows(static_cast<size_t>(to - from) * half);
            restore(bytes + at[part], at[part + 1] - at[part], rows, half, 1);
            std::ranges::transform(rows, negative.weight.row(from), [](int weight) { return static_cast<uint8_t>(std::min(weight * QUARTER, 255)); });
        });
    });
    if (broken) throw std::invalid_argument("négatif abîmé");
    return negative;
}

}  // namespace fusion
