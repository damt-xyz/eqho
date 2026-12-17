// Vendored from sherpa-onnx v2.0.4 (Apache-2.0, https://github.com/k2-fsa/sherpa-onnx). Do not edit.
package com.k2fsa.sherpa.onnx

data class QnnConfig(
    var backendLib: String = "",
    var contextBinary: String = "",
    var systemLib: String = "",
    var htpPerfMode: Boolean = false,
)
