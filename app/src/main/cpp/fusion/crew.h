#pragma once
#include <condition_variable>
#include <functional>
#include <mutex>
#include <thread>
#include <vector>

namespace fusion {

/**
 * Des fils qui se partagent les lignes d'une image. Ils restent en place d'une étape à l'autre : en créer à chaque fois
 * coûterait plus cher que certaines étapes. Ils héritent de la priorité du fil qui crée l'équipe.
 */
class Crew {
public:
    explicit Crew(int size = 0);
    ~Crew();
    Crew(const Crew&) = delete;
    Crew& operator=(const Crew&) = delete;

    using Work = std::function<void(int from, int to)>;

    /**
     * Appelle [work] avec des bandes de lignes, et rend la main quand toutes sont faites. Les bandes sont plus nombreuses que
     * les cœurs : un cœur rapide en fait davantage.
     *
     * @param least lignes d'une bande, au moins : une étape qui prépare quelque chose au début de chaque bande en veut de grandes.
     */
    void rows(int count, const Work& work, int least = 16) const;

private:
    void help();
    void take(std::unique_lock<std::mutex>& lock) const;

    std::vector<std::thread> helpers_;
    mutable std::mutex caller_, mutex_;
    mutable std::condition_variable wake_, done_;
    mutable const Work* work_ = nullptr;
    mutable int count_ = 0, parts_ = 0, next_ = 0, left_ = 0;
    bool over_ = false;
};

}  // namespace fusion
