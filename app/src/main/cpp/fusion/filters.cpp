#include "filters.h"

namespace fusion {

void blur(const Plane<float>& in, Plane<float>& out, int reach, const Crew& crew) {
    const int width = in.width(), height = in.height();
    Plane<float> across(width, height);
    const float share = 1.f / (2 * reach + 1);
    crew.rows(height, [&](int from, int to) {
        for (int y = from; y < to; ++y) {
            const float* p = in.row(y);
            float* q = across.row(y);
            double total = 0;
            for (int x = -reach; x <= reach; ++x) total += p[std::clamp(x, 0, width - 1)];
            for (int x = 0; x < width; ++x) {
                q[x] = static_cast<float>(total) * share;
                total += p[std::min(x + reach + 1, width - 1)] - p[std::max(x - reach, 0)];
            }
        }
    });
    crew.rows(height, [&](int from, int to) {
        std::vector<double> total(width, 0.);
        for (int y = from - reach; y <= from + reach; ++y) {
            const float* p = across.near(y);
            for (int x = 0; x < width; ++x) total[x] += p[x];
        }
        for (int y = from; y < to; ++y) {
            float* q = out.row(y);
            const float* in_ = across.near(y + reach + 1);
            const float* out_ = across.near(y - reach);
            for (int x = 0; x < width; ++x) {
                q[x] = static_cast<float>(total[x]) * share;
                total[x] += in_[x] - out_[x];
            }
        }
    });
}

Plane<float> half(const Plane<float>& in, const Crew& crew) {
    Plane<float> out(std::max(1, in.width() / 2), std::max(1, in.height() / 2));
    crew.rows(out.height(), [&](int from, int to) {
        for (int y = from; y < to; ++y) {
            const float* top = in.near(2 * y);
            const float* bottom = in.near(2 * y + 1);
            float* q = out.row(y);
            for (int x = 0; x < out.width(); ++x) q[x] = .25f * (top[2 * x] + top[2 * x + 1] + bottom[2 * x] + bottom[2 * x + 1]);
        }
    });
    return out;
}

Guided guide(const Plane<float>& guide, const Plane<float>& image, int reach, float strength, const Crew& crew) {
    const int width = guide.width(), height = guide.height();
    Plane<float> meanG(width, height), meanI(width, height), meanGG(width, height), meanGI(width, height), work(width, height);
    blur(guide, meanG, reach, crew);
    blur(image, meanI, reach, crew);
    auto product = [&](const Plane<float>& a, const Plane<float>& b, Plane<float>& mean) {
        crew.rows(height, [&](int from, int to) {
            for (int y = from; y < to; ++y) {
                const float *p = a.row(y), *q = b.row(y);
                float* r = work.row(y);
                for (int x = 0; x < width; ++x) r[x] = p[x] * q[x];
            }
        });
        blur(work, mean, reach, crew);
    };
    product(guide, guide, meanGG);
    product(guide, image, meanGI);
    crew.rows(height, [&](int from, int to) {
        for (int y = from; y < to; ++y) {
            const float *g = meanG.row(y), *i = meanI.row(y);
            float *gg = meanGG.row(y), *gi = meanGI.row(y);
            for (int x = 0; x < width; ++x) {
                const float slope = (gi[x] - g[x] * i[x]) / (gg[x] - g[x] * g[x] + strength);
                gg[x] = slope;
                gi[x] = i[x] - slope * g[x];
            }
        }
    });
    Guided out{Plane<float>(width, height), Plane<float>(width, height)};
    blur(meanGG, out.slope, reach, crew);
    blur(meanGI, out.offset, reach, crew);
    return out;
}

}  // namespace fusion
