Copy of https://github.com/dkaraush/tinyasr at commit 39021c5372df3d311c9968583c60331e03ab097b
(2026-12-23), GPL-3.0-or-later. `src/`, `include/` and `LICENSE` are unchanged; `Cargo.toml` only has
a `[lints.rust]` block added at the end.
The models are not in here: Eqho downloads them on demand (see `eqho-core/src/tinypacks.rs`).
To update: copy the same files from a newer commit, run `cargo test -p eqho-tiny`, change this note.
