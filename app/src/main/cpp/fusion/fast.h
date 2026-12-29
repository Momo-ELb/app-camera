#pragma once
#include <algorithm>
#include <bit>
#include <cmath>
#include <cstdint>

namespace fusion {

// Des formules sans test ni appel : le compilateur en calcule plusieurs à la fois. Leur erreur ne se voit pas sur une image.

/** Logarithme en base 2 d'un nombre positif, à 2e-5 près. */
inline float quickLog2(float x) {
    const auto bits = std::bit_cast<uint32_t>(x);
    const auto m = std::bit_cast<float>((bits & 0x007FFFFFu) | 0x3F800000u);
    return static_cast<float>(static_cast<int>(bits >> 23) - 127) - 2.79415368f + m * (5.06975632f + m * (-3.52021884f + m * (1.61017755f + m * (-.409475586f + m * .0439286278f))));
}

/** 2 à la puissance [x], à 4e-6 près. */
inline float quickExp2(float x) {
    const float y = std::clamp(x, -126.f, 126.f), whole = std::floor(y), t = y - whole;
    const auto power = std::bit_cast<float>(static_cast<uint32_t>(static_cast<int>(whole) + 127) << 23);
    return power * (1.0000036f + t * (.692969551f + t * (.241621323f + t * (.0517177355f + t * .0136839829f))));
}

}  // namespace fusion
