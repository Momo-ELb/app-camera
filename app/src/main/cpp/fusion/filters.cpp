#include "filters.h"

#include <array>

namespace fusion {
namespace {

/** Pour un petit carré, additionner tout à chaque fois va plus vite que tenir une somme à jour. */
template <int REACH>
void narrow(const Plane<float>& in, Plane<float>& out, const Crew& crew) {
    constexpr int SIDE = 2 * REACH + 1;
    const int width = in.width();
    crew.rows(in.height(), [&](int from, int to) {
        std::vector<float> column(static_cast<size_t>(width) + 2 * REACH);
        float* c = column.data() + REACH;
        for (int y = from; y < to; ++y) {
            std::copy_n(in.near(y - REACH), width, c);
            for (int j = 1 - REACH; j <= REACH; ++j) {
                const float* p = in.near(y + j);
                for (int x = 0; x < width; ++x) c[x] += p[x];
            }
            for (int i = 1; i <= REACH; ++i) c[-i] = c[0], c[width - 1 + i] = c[width - 1];
            float* q = out.row(y);
            for (int x = 0; x < width; ++x) {
                float total = 0;
                for (int i = -REACH; i <= REACH; ++i) total += c[x + i];
                q[x] = total * (1.f / (SIDE * SIDE));
            }
        }
    });
}

/** La somme de chaque colonne et de chaque ligne suit le carré qui avance. */
void wide(const Plane<float>& in, Plane<float>& out, int reach, const Crew& crew) {
    const int width = in.width(), height = in.height();
    Plane<float> across(width, height);
    const float share = 1.f / static_cast<float>(2 * reach + 1);
    crew.rows(height, [&](int from, int to) {
        for (int y = from; y < to; ++y) {
            const float* p = in.row(y);
            float* q = across.row(y);
            double total = 0;
            for (int x = -reach; x <= reach; ++x) total += p[std::clamp(x, 0, width - 1)];
            for (int x = 0; x < width; ++x) {
                q[x] = static_cast<float>(total) * share;
                // En double précision, ce qui sort est exactement ce qui était entré : la somme ne dérive pas.
                total += static_cast<double>(p[std::min(x + reach + 1, width - 1)]) - p[std::max(x - reach, 0)];
            }
        }
    });
    // Au début de chaque bande, il faut additionner tout le carré : de grandes bandes.
    crew.rows(height, [&](int from, int to) {
        std::vector<double> total(width, 0.);
        for (int y = from - reach; y <= from + reach; ++y) {
            const float* p = across.near(y);
            for (int x = 0; x < width; ++x) total[x] += p[x];
        }
        for (int y = from; y < to; ++y) {
            float* q = out.row(y);
            const float *next = across.near(y + reach + 1), *gone = across.near(y - reach);
            for (int x = 0; x < width; ++x) {
                q[x] = static_cast<float>(total[x]) * share;
                total[x] += static_cast<double>(next[x]) - gone[x];
            }
        }
    }, std::max(16, 6 * reach));
}

/** Où lire, et combien compte chacun des quatre pixels autour d'un point (courbe de Catmull-Rom). */
struct Tap {
    std::array<int, 4> at;
    std::array<float, 4> share;
};

std::vector<Tap> taps(int from, int to, float scale) {
    std::vector<Tap> all(to);
    for (int i = 0; i < to; ++i) {
        const float x = (static_cast<float>(i) + .5f) * scale - .5f, floor = std::floor(x), t = x - floor;
        for (int k = 0; k < 4; ++k) all[i].at[k] = std::clamp(static_cast<int>(floor) + k - 1, 0, from - 1);
        all[i].share = {t * (-.5f + t * (1 - .5f * t)), 1 + t * t * (-2.5f + 1.5f * t), t * (.5f + t * (2 - 1.5f * t)), t * t * (-.5f + .5f * t)};
    }
    return all;
}

}  // namespace

void blur(const Plane<float>& in, Plane<float>& out, int reach, const Crew& crew) {
    if (reach == 1) return narrow<1>(in, out, crew);
    if (reach == 2) return narrow<2>(in, out, crew);
    wide(in, out, reach, crew);
}

Plane<float> half(const Plane<float>& in, const Crew& crew) {
    Plane<float> out(std::max(1, in.width() / 2), std::max(1, in.height() / 2));
    crew.rows(out.height(), [&](int from, int to) {
        for (int y = from; y < to; ++y) {
            const float *top = in.near(2 * y), *bottom = in.near(2 * y + 1);
            float* q = out.row(y);
            for (int x = 0; x < out.width(); ++x) q[x] = .25f * (top[2 * x] + top[2 * x + 1] + bottom[2 * x] + bottom[2 * x + 1]);
        }
    });
    return out;
}

Plane<float> resize(const Plane<float>& in, int width, int height, float across, float down, const Crew& crew) {
    const std::vector<Tap> columns = taps(in.width(), width, across), lines = taps(in.height(), height, down);
    Plane<float> wide(width, in.height()), out(width, height);
    crew.rows(in.height(), [&](int from, int to) {
        for (int y = from; y < to; ++y) {
            const float* p = in.row(y);
            float* q = wide.row(y);
            for (int x = 0; x < width; ++x) {
                const auto& [at, share] = columns[x];
                q[x] = p[at[0]] * share[0] + p[at[1]] * share[1] + p[at[2]] * share[2] + p[at[3]] * share[3];
            }
        }
    });
    crew.rows(height, [&](int from, int to) {
        for (int y = from; y < to; ++y) {
            const auto& [at, share] = lines[y];
            const float *a = wide.row(at[0]), *b = wide.row(at[1]), *c = wide.row(at[2]), *d = wide.row(at[3]);
            float* q = out.row(y);
            for (int x = 0; x < width; ++x) q[x] = std::max(a[x] * share[0] + b[x] * share[1] + c[x] * share[2] + d[x] * share[3], 0.f);
        }
    });
    return out;
}

void enlarge(const Plane<float>& small, int scale, int y, float* out, int width) {
    const float v = std::clamp((static_cast<float>(y) + .5f) / static_cast<float>(scale) - .5f, 0.f, static_cast<float>(small.height() - 1));
    const int top = static_cast<int>(v), cells = small.width(), start = scale / 2;
    const float *a = small.row(top), *b = small.near(top + 1), down = v - static_cast<float>(top);
    const auto cell = [&](int i) { return a[i] + (b[i] - a[i]) * down; };
    float shares[8];
    for (int k = 0; k < scale; ++k) shares[k] = (static_cast<float>(k) + .5f) / static_cast<float>(scale);
    float left = cell(0);
    std::fill_n(out, std::min(start, width), left);
    int x = start;
    for (int i = 1; i < cells && x + scale <= width; ++i, x += scale) {
        const float right = cell(i), step = right - left;
        for (int k = 0; k < scale; ++k) out[x + k] = left + step * shares[k];
        left = right;
    }
    for (; x < width; ++x) out[x] = left;
}

Guide::Guide(const Plane<float>& guide, int reach, float strength, const Crew& crew)
    : guide_(guide), reach_(reach), strength_(strength), crew_(crew), mean_(guide.width(), guide.height()), variance_(guide.width(), guide.height()) {
    const int width = guide.width(), height = guide.height();
    Plane<float> work(width, height);
    blur(guide, mean_, reach, crew);
    crew.rows(height, [&](int from, int to) {
        for (int y = from; y < to; ++y) {
            const float* g = guide.row(y);
            float* w = work.row(y);
            for (int x = 0; x < width; ++x) w[x] = g[x] * g[x];
        }
    });
    blur(work, variance_, reach, crew);
    crew.rows(height, [&](int from, int to) {
        for (int y = from; y < to; ++y) {
            const float* m = mean_.row(y);
            float* v = variance_.row(y);
            for (int x = 0; x < width; ++x) v[x] = std::max(v[x] - m[x] * m[x], 0.f);
        }
    });
}

Guided Guide::self() const {
    const int width = mean_.width(), height = mean_.height();
    Plane<float> slope(width, height), offset(width, height);
    crew_.rows(height, [&](int from, int to) {
        for (int y = from; y < to; ++y) {
            const float *m = mean_.row(y), *v = variance_.row(y);
            float *a = slope.row(y), *b = offset.row(y);
            for (int x = 0; x < width; ++x) a[x] = v[x] / (v[x] + strength_), b[x] = m[x] * (1 - a[x]);
        }
    });
    Guided out{Plane<float>(width, height), Plane<float>(width, height)};
    blur(slope, out.slope, reach_, crew_);
    blur(offset, out.offset, reach_, crew_);
    return out;
}

Guided Guide::fit(const Plane<float>& image) const {
    const int width = mean_.width(), height = mean_.height();
    Plane<float> mean(width, height), slope(width, height), work(width, height);
    blur(image, mean, reach_, crew_);
    crew_.rows(height, [&](int from, int to) {
        for (int y = from; y < to; ++y) {
            const float *g = guide_.row(y), *i = image.row(y);
            float* w = work.row(y);
            for (int x = 0; x < width; ++x) w[x] = g[x] * i[x];
        }
    });
    blur(work, slope, reach_, crew_);
    crew_.rows(height, [&](int from, int to) {
        for (int y = from; y < to; ++y) {
            const float *m = mean_.row(y), *v = variance_.row(y);
            float *a = slope.row(y), *b = mean.row(y);
            for (int x = 0; x < width; ++x) {
                a[x] = (a[x] - m[x] * b[x]) / (v[x] + strength_);
                b[x] -= a[x] * m[x];
            }
        }
    });
    Guided out{std::move(work), Plane<float>(width, height)};
    blur(slope, out.slope, reach_, crew_);
    blur(mean, out.offset, reach_, crew_);
    return out;
}

}  // namespace fusion
