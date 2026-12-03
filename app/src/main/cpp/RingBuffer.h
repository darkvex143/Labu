#pragma once

#include <algorithm>
#include <atomic>
#include <cstddef>
#include <cstdint>
#include <cstring>
#include <vector>

namespace labu::audio {

/**
 * Lock-free single-producer / single-consumer (SPSC) ring buffer.
 * Capacity is rounded up to a power of two so index masking avoids modulo division.
 * All memory is allocated once at construction time for real-time audio safety.
 */
template <typename T>
class SpscRingBuffer {
public:
    explicit SpscRingBuffer(size_t requestedCapacity)
        : capacity_(nextPowerOfTwo(std::max<size_t>(requestedCapacity, 64))),
          mask_(capacity_ - 1),
          buffer_(capacity_) {}

    size_t write(const T* data, size_t count) noexcept {
        if (!data || count == 0) return 0;

        const size_t writeIdx = writeIndex_.load(std::memory_order_relaxed);
        const size_t readIdx = readIndex_.load(std::memory_order_acquire);
        const size_t freeSpace = capacity_ - (writeIdx - readIdx);
        const size_t toWrite = std::min(count, freeSpace);
        if (toWrite == 0) return 0;

        const size_t offset = writeIdx & mask_;
        const size_t firstPart = std::min(toWrite, capacity_ - offset);
        std::memcpy(buffer_.data() + offset, data, firstPart * sizeof(T));

        const size_t secondPart = toWrite - firstPart;
        if (secondPart > 0) {
            std::memcpy(buffer_.data(), data + firstPart, secondPart * sizeof(T));
        }

        writeIndex_.store(writeIdx + toWrite, std::memory_order_release);
        return toWrite;
    }

    size_t read(T* out, size_t count) noexcept {
        if (!out || count == 0) return 0;

        const size_t readIdx = readIndex_.load(std::memory_order_relaxed);
        const size_t writeIdx = writeIndex_.load(std::memory_order_acquire);
        const size_t available = writeIdx - readIdx;
        const size_t toRead = std::min(count, available);
        if (toRead == 0) return 0;

        const size_t offset = readIdx & mask_;
        const size_t firstPart = std::min(toRead, capacity_ - offset);
        std::memcpy(out, buffer_.data() + offset, firstPart * sizeof(T));

        const size_t secondPart = toRead - firstPart;
        if (secondPart > 0) {
            std::memcpy(out + firstPart, buffer_.data(), secondPart * sizeof(T));
        }

        readIndex_.store(readIdx + toRead, std::memory_order_release);
        return toRead;
    }

    size_t availableToRead() const noexcept {
        const size_t writeIdx = writeIndex_.load(std::memory_order_acquire);
        const size_t readIdx = readIndex_.load(std::memory_order_acquire);
        return writeIdx - readIdx;
    }

    size_t availableToWrite() const noexcept {
        return capacity_ - availableToRead();
    }

    size_t capacity() const noexcept { return capacity_; }

    /**
     * Consumer-safe reset or synchronized clear when producer/consumer are quiesced.
     * Advances readIndex to match writeIndex so no stale audio remains.
     */
    void clearConsumerSide() noexcept {
        const size_t writeIdx = writeIndex_.load(std::memory_order_acquire);
        readIndex_.store(writeIdx, std::memory_order_release);
    }

    void reset() noexcept {
        readIndex_.store(0, std::memory_order_release);
        writeIndex_.store(0, std::memory_order_release);
    }

private:
    static size_t nextPowerOfTwo(size_t n) noexcept {
        size_t p = 1;
        while (p < n) p <<= 1;
        return p;
    }

    const size_t capacity_;
    const size_t mask_;
    std::vector<T> buffer_;

    alignas(64) std::atomic<size_t> writeIndex_{0};
    alignas(64) std::atomic<size_t> readIndex_{0};
};

} // namespace labu::audio
