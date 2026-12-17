// Vendored from sherpa-onnx v2.0.4 (Apache-2.0, https://github.com/k2-fsa/sherpa-onnx). Do not edit.
package com.k2fsa.sherpa.onnx

// Kaldi offline models
data class KaldiModelConfig(
    var modelDir: String = "",
    var tokens: String = "",
    var dither: Float = 0.0f,
)
