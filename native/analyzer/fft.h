/*
 * Copyright (C) 2026 Kushagra Singh
 *
 * This program is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation, either version 3 of the License, or (at your
 * option) any later version.
 *
 * This program is distributed in the hope that it will be useful, but
 * WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General
 * Public License for more details.
 *
 * You should have received a copy of the GNU General Public License along
 * with this program. If not, see <https://www.gnu.org/licenses/>.
 */

#pragma once

#include <cmath>
#include <cstddef>
#include <utility>
#include <vector>

namespace bitchord::smart {

// The unnormalized FFT of a real frame, for the analyzers' spectra.
//
// Two things make it cheaper than transforming the frame as complex numbers.
// The samples are real, so a frame of `size` packs into a transform half as
// long. And the twiddle factors are worked out once per size rather than by
// repeated multiplication inside every frame, which also leaves the butterfly
// loops free of dependencies, so the compiler can vectorize them.
//
// `size` must be a power of two, at least 4. One instance per thread: the
// working arrays are reused from frame to frame.
class RealFft {
 public:
  explicit RealFft(size_t size)
      : half_(size / 2),
        re_(size / 2),
        im_(size / 2),
        split_cos_(size / 2),
        split_sin_(size / 2),
        swap_(size / 2) {
    constexpr double kTwoPi = 6.28318530717958647692;
    for (size_t index = 0; index < half_; ++index) {
      const double angle = -kTwoPi * static_cast<double>(index) / static_cast<double>(size);
      split_cos_[index] = std::cos(angle);
      split_sin_[index] = std::sin(angle);
    }
    for (size_t length = 2; length <= half_; length <<= 1) {
      for (size_t offset = 0; offset < length / 2; ++offset) {
        const double angle = -kTwoPi * static_cast<double>(offset) / static_cast<double>(length);
        stage_cos_.push_back(std::cos(angle));
        stage_sin_.push_back(std::sin(angle));
      }
    }
    for (size_t index = 1, swapped = 0; index < half_; ++index) {
      size_t bit = half_ >> 1;
      for (; swapped & bit; bit >>= 1) swapped ^= bit;
      swapped ^= bit;
      swap_[index] = swapped;
    }
  }

  // Transforms samples[i] * window[i], and writes |X[bin]|^2 for bins 0
  // through size / 2 into `power`, which must hold size / 2 + 1 values.
  void Power(const float* samples, const double* window, double* power) {
    for (size_t index = 0; index < half_; ++index) {
      const size_t to = swap_[index];
      re_[to] = samples[2 * index] * window[2 * index];
      im_[to] = samples[2 * index + 1] * window[2 * index + 1];
    }

    double* const re = re_.data();
    double* const im = im_.data();
    const double* cosines = stage_cos_.data();
    const double* sines = stage_sin_.data();
    for (size_t length = 2; length <= half_; length <<= 1) {
      const size_t wing = length / 2;
      for (size_t start = 0; start < half_; start += length) {
        Butterflies(re + start, im + start, re + start + wing, im + start + wing, cosines, sines, wing);
      }
      cosines += wing;
      sines += wing;
    }

    // Takes the two interleaved half-length spectra apart again.
    power[0] = (re[0] + im[0]) * (re[0] + im[0]);
    power[half_] = (re[0] - im[0]) * (re[0] - im[0]);
    for (size_t bin = 1; bin < half_; ++bin) {
      const size_t mirror = half_ - bin;
      const double even_re = 0.5 * (re[bin] + re[mirror]);
      const double even_im = 0.5 * (im[bin] - im[mirror]);
      const double odd_re = 0.5 * (im[bin] + im[mirror]);
      const double odd_im = 0.5 * (re[mirror] - re[bin]);
      const double x_re = even_re + odd_re * split_cos_[bin] - odd_im * split_sin_[bin];
      const double x_im = even_im + odd_re * split_sin_[bin] + odd_im * split_cos_[bin];
      power[bin] = x_re * x_re + x_im * x_im;
    }
  }

 private:
  static void Butterflies(
    double* __restrict even_re,
    double* __restrict even_im,
    double* __restrict odd_re,
    double* __restrict odd_im,
    const double* __restrict cosines,
    const double* __restrict sines,
    size_t count
  ) {
    for (size_t offset = 0; offset < count; ++offset) {
      const double re = odd_re[offset] * cosines[offset] - odd_im[offset] * sines[offset];
      const double im = odd_re[offset] * sines[offset] + odd_im[offset] * cosines[offset];
      odd_re[offset] = even_re[offset] - re;
      odd_im[offset] = even_im[offset] - im;
      even_re[offset] += re;
      even_im[offset] += im;
    }
  }

  size_t half_;
  std::vector<double> re_;
  std::vector<double> im_;
  std::vector<double> stage_cos_;
  std::vector<double> stage_sin_;
  std::vector<double> split_cos_;
  std::vector<double> split_sin_;
  std::vector<size_t> swap_;
};

}  // namespace bitchord::smart
