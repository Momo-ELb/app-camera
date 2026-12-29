#pragma once
#include "develop.h"

namespace fusion {

/**
 * Réduit une rafale assemblée à quelques mégaoctets : de quoi changer le rendu d'une photo bien après l'avoir prise. L'arrondi reste dix
 * fois plus faible que le bruit, et ne se voit donc pas.
 */
std::vector<uint8_t> pack(const Negative& negative, const Crew& crew);

/** @throws std::invalid_argument quand ces octets ne viennent pas de [pack], ou qu'il en manque. */
Negative unpack(const uint8_t* bytes, size_t size, const Crew& crew);

}  // namespace fusion
