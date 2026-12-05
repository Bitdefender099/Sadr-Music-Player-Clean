# Audio-only singer identity: implementation gate

## Required behavior

Sadr must identify a vocalist from the decoded music signal itself. Track tags, filenames,
album metadata, and user-entered names must never be treated as evidence for automatic
recognition. If the result is uncertain or outside the enrolled reference set, Sadr must
return an unknown result and ask the listener to confirm.

## Research findings

- Sony CSL Paris' `ssl-singer-identity` documents pretrained BYOL/contrastive-family encoders,
  44.1 kHz input, and 1000-dimensional embeddings. It provides TorchScript checkpoints, but
  its README says singer-identification classifier training is "Coming soon". It is not a
  ready-made named singer classifier for Sadr.
- ONNX Runtime supports Android, but the Sony project does not document an ONNX export.
  TorchScript-to-ONNX or ExecuTorch conversion must be proven, not assumed.
- Demucs is MIT-licensed and can separate vocals, but the upstream repository is archived.
  demixr demonstrates a mobile ONNX-based Demucs integration. Vocal separation is optional
  preprocessing, not proof of singer identity.
- Published evaluations include VocalSet, M4Singer, NUS-48E and VCTK. They do not establish
  accuracy on Persian commercial recordings or Sadr's target catalogue.

## Proposed pipeline

1. Read decoded PCM from the existing post-decode audio path. Never inspect metadata for identity.
2. Analyze short windows off the playback-critical thread.
3. Detect singing/vocal activity and, if required by validation, separate vocals with an
   optional downloadable model.
4. Resample to the encoder's required 44.1 kHz mono input and compute embeddings.
5. Compare against multiple user-confirmed reference embeddings per singer.
6. Require calibrated similarity and top-two margin thresholds. Otherwise return UNKNOWN.
7. Only after a confirmed match, connect the singer identity to that user's personal EQ profile.

## Current code status

`AudioSingerIdentityMatcher` implements only the safe matching layer and unit tests. It accepts
embeddings and user-confirmed reference samples, rejects a one-singer-only reference set,
and refuses low-similarity or ambiguous matches. It does NOT extract embeddings, run a neural
network, separate vocals, or recognize singers from live playback. It is not wired into
playback and must not be presented as completed singer recognition.

## Release gate

Do not ship automatic singer identification until all of these are true:

- A mobile-compatible model artifact is selected and its license/provenance is reviewed.
- Model conversion and inference are verified on Android.
- Reference enrollment works with user-confirmed samples and persists locally.
- Thresholds are calibrated on held-out songs, not clips from the same recordings.
- Evaluation includes Persian male/female singers, different eras, live/studio versions,
  duets, backing vocals, and instrumental passages.
- Unknown/ambiguous cases reliably abstain.
- Battery, latency, RAM, download size, and playback interruption are measured on a real phone.

## Upstream references

- https://github.com/SonyCSLParis/ssl-singer-identity
- https://onnxruntime.ai/docs/get-started/with-mobile.html
- https://github.com/facebookresearch/demucs
- https://github.com/demixr/demixr-app
