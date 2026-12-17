// Vendored from sherpa-onnx v2.0.4 (Apache-2.0, https://github.com/k2-fsa/sherpa-onnx). Do not edit.
package com.k2fsa.sherpa.onnx

data class HomophoneReplacerConfig(
    var dictDir: String = "", // unused
    var lexicon: String = "",
    var ruleFsts: String = "",
)
