# tinyasr (vendored)

Source of the tinyasr speech recognition library, copied from
https://github.com/dkaraush/tinyasr at commit `c2e03f26442ab2e4b9e14c3919a85eede2f86d84`,
with one change for dictation, kept as a patch in `patches/`:

- `0001-end-sentence-after-1.6s-silence.patch`: a live sentence ends after 1.6 s of silence, even
  when the end-of-turn head says the speaker goes on (upstream waits 3 s).

Only `Cargo.toml`, `src/`, `include/` and `LICENSE` are kept. The model files are
downloaded from Hugging Face at build time. Licensed under the Apache License 2.0 (see `LICENSE`).
