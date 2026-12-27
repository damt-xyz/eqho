// The listening pill of picture 1, drawn by the app's own code. Writes 1680x306 premultiplied RGBA.
// From this folder: rustc -O --edition 2024 pill.rs -o <work>/pill && <work>/pill <work>/pill.raw
#![allow(dead_code)]
#[path = "../../../rust/apps/eqho/eqho-core/src/pillfx.rs"]
mod pillfx;

fn main() {
    let out = std::env::args().nth(1).expect("usage: pill <out.raw>");
    let time = 1.7;
    let rgba = pillfx::render_premul_rgba(1680, 306, time, 0.75, 0.0, 1.0, Some((0.8, 0.55, 2.0 + time)));
    std::fs::write(out, rgba).expect("write the pill");
}
