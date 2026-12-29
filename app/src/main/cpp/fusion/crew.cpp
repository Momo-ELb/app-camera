#include "crew.h"

#include <algorithm>
#include <cstdint>

namespace fusion {
namespace {

/** Bandes par cœur. */
constexpr int SHARES = 3;

}  // namespace

Crew::Crew(int size) {
    const int hands = size > 0 ? size : std::max(1, static_cast<int>(std::thread::hardware_concurrency()));
    helpers_.reserve(hands - 1);
    for (int i = 1; i < hands; ++i) helpers_.emplace_back([this] { help(); });
}

Crew::~Crew() {
    {
        const std::lock_guard lock(mutex_);
        over_ = true;
    }
    wake_.notify_all();
    for (auto& helper : helpers_) helper.join();
}

void Crew::rows(int count, const Work& work, int least) const {
    const int hands = static_cast<int>(helpers_.size()) + 1, parts = std::clamp(count / std::max(least, 1), 1, hands * SHARES);
    if (parts == 1 || hands == 1) return work(0, count);
    const std::lock_guard alone(caller_);
    std::unique_lock lock(mutex_);
    work_ = &work, count_ = count, parts_ = parts, left_ = parts, next_ = 0;
    wake_.notify_all();
    take(lock);
    done_.wait(lock, [this] { return left_ == 0; });
}

void Crew::help() {
    std::unique_lock lock(mutex_);
    while (true) {
        wake_.wait(lock, [this] { return over_ || next_ < parts_; });
        if (over_) return;
        take(lock);
    }
}

void Crew::take(std::unique_lock<std::mutex>& lock) const {
    const auto share = [this](int i) { return static_cast<int>(static_cast<int64_t>(count_) * i / parts_); };
    while (next_ < parts_) {
        const int part = next_++, from = share(part), to = share(part + 1);
        const Work& work = *work_;
        lock.unlock();
        work(from, to);
        lock.lock();
        if (--left_ == 0) done_.notify_all();
    }
}

}  // namespace fusion
