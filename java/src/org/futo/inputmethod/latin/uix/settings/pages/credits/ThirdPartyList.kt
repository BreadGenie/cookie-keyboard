package org.futo.inputmethod.latin.uix.settings.pages.credits


data class ThirdPartyItem(
    val name: String,
    val description: String,
    val projectUrl: String,
    val copyright: String,
    val license: License
)

typealias TP = ThirdPartyItem

@Suppress("HardCodedStringLiteral")
val ThirdPartyList: List<ThirdPartyItem> = listOf(
    TP("Parakeet TDT 0.6B v2", "English speech recognition model — Parakeet TDT 0.6B v2",
        "https://huggingface.co/nvidia/parakeet-tdt-0.6b-v2",
        "Trained by NVIDIA. Licensed under Creative Commons Attribution 4.0 International: https://creativecommons.org/licenses/by/4.0/ . Converted to ONNX and quantized to int8 by the sherpa-onnx project: https://github.com/k2-fsa/sherpa-onnx . Export revision 84b478d541cdbf0c296a7ab5f1e20a6f8f998114. No further model modifications by Cookie. NVIDIA does not endorse Cookie.",
        License.PARAKEET_CC_BY_4_0),
    TP("Cohere Transcribe 2.0 Nano", "Speech recognition model — Cohere Transcribe 2.0 Nano",
        "https://huggingface.co/CohereLabs/cohere-transcribe-2.0-nano",
        "Trained by Cohere. Licensed under the Apache License, Version 2.0. Converted to ONNX and quantized to int8 by the sherpa-onnx project: https://github.com/k2-fsa/sherpa-onnx . Export revision e8087fbfca7657daa7b26e19b91f4c4ce4f366ac. No further model modifications by Cookie. Cohere does not endorse Cookie.",
        License.Apache2),
    TP("sherpa-onnx", "Speech recognition runtime — sherpa-onnx",
        "https://github.com/k2-fsa/sherpa-onnx",
        "Apache License, Version 2.0. Copyright details are in the bundled license text. sherpa-onnx is used to run the Parakeet TDT and Cohere Transcribe models; Cookie carries the Kotlin API from v2.0.4 and an ARM64 JNI runtime built from unmodified source at commit 6c0b71b67a56dfde0ceb08e41789e66419818583, without text-to-speech and speaker diarization.",
        License.SHERPA_ONNX_APACHE_2),
    TP("ONNX Runtime", "Neural network inference — ONNX Runtime",
        "https://github.com/microsoft/onnxruntime",
        "Copyright (c) Microsoft Corporation. All rights reserved. Bundled as the ONNX execution provider inside the sherpa-onnx ARM64 runtime.",
        License.ONNX_RUNTIME_MIT),
    TP("ONNX Runtime third-party notices", "Third-party notices for ONNX Runtime dependencies",
        "https://github.com/microsoft/onnxruntime",
        "Copyright notices for the third-party components distributed inside ONNX Runtime, bundled in full as required by their licenses.",
        License.ONNX_RUNTIME_THIRD_PARTY_NOTICES),
    TP("Silero VAD", "Voice activity detection — Silero VAD", "https://github.com/snakers4/silero-vad",
        "Copyright Silero Team", License.SILERO_MIT),
    TP(
        "AOSP LatinIME",
        "Keyboard based on AOSP LatinIME",
        "https://android.googlesource.com/platform/packages/inputmethods/LatinIME/",
        "Copyright (c) 2011 The Android Open Source Project",
        License.Apache2
    ),
    TP(
        "OpenAI Whisper",
        "Voice Input powered by OpenAI Whisper",
        "https://github.com/openai/whisper",
        "Copyright (c) 2022 OpenAI",
        License.Apache2
    ),
    TP(
        "ggml projects",
        "whisper.cpp, llama.cpp, ggml",
        "https://ggml.ai",
        "Copyright (c) 2023 Georgi Gerganov",
        License.MIT
    ),
    TP(
        "mozc",
        "Japanese input powered by mozc",
        "https://github.com/google/mozc",
        "Copyright (c) 2010-2018, Google Inc",
        License.BSD3
    ),
    TP(
        "Feather Icons",
        "Feather Icons",
        "https://feathericons.com",
        "Copyright (c) 2013-2017 Cole Bemis",
        License.MIT,
    ),
    TP(
        "WebRTC VAD",
        "WebRTC VAD",
        "https://webrtc.org",
        "Copyright (c) 2011 The WebRTC project authors",
        License.BSD3
    ),
    TP(
        "android-vad",
        "android-vad",
        "https://github.com/gkonovalov/android-vad",
        "Copyright (c) 2023 Georgiy Konovalov",
        License.MIT
    ),
    TP(
        "LineageOS LatinIME",
        "Some keyboard layouts used from LineageOS",
        "https://github.com/LineageOS/android_packages_inputmethods_LatinIME",
        "Copyright (c) 2015 The CyanogenMod Project",
        License.Apache2
    ),
    TP(
        "Reorderable",
        "Reorderable",
        "https://github.com/Calvin-LL/Reorderable",
        "Copyright (c) 2023 Calvin Liang",
        License.Apache2
    ),
    TP(
        "Noto Emoji",
        "Noto Emoji",
        "https://fonts.google.com/noto/specimen/Noto+Emoji",
        "Copyright (c) 2013 Google LLC",
        License.OFL1_1
    ),
    TP(
        "Noto Mono",
        "Noto Mono",
        "https://fonts.google.com/noto",
        "Copyright (c) 2022 The Noto Project Authors",
        License.OFL1_1
    ),
    TP(
        "Anton Font",
        "Anton Font",
        "https://fonts.google.com/specimen/Anton",
        "Copyright (c) 2020 The Anton Project Authors",
        License.OFL1_1
    ),
    TP(
        "mozc dictionaries",
        "Japanese dictionaries include data from IPAdic",
        "https://github.com/google/mozc",
        "Copyright (c) 2000, 2001, 2002, 2003 Nara Institute of Science and Technology.  All Rights Reserved.",
        License.NAIST_2003
    ),
    TP(
        "UT Dictionary",
        "Japanese dictionaries enriched with UT Dictionary project which includes sources listed below",
        "https://github.com/utuhiro78/merge-ut-dictionaries",
        "Copyright (c) utuhiro78",
        License.Apache2
    ),
    TP(
        "Wikipedia",
        "Japanese dictionaries - Wikipedia",
        "https://ja.wikipedia.org/wiki/Wikipedia:%E3%82%A6%E3%82%A3%E3%82%AD%E3%83%9A%E3%83%87%E3%82%A3%E3%82%A2%E3%82%92%E4%BA%8C%E6%AC%A1%E5%88%A9%E7%94%A8%E3%81%99%E3%82%8B",
        "Copyright (c) Wikipedia",
        License.CC_BY_SA_4_0
    ),
    TP(
        "alt-cannadic",
        "Japanese dictionaries - alt-cannadic",
        "http://web.archive.org/https://ja.osdn.net/projects/alt-cannadic/wiki/FrontPage",
        "Copyright (c) alt-cannadic authors",
        License.GPL_V2
    ),
    TP(
        "edict2",
        "Japanese dictionaries - edict2",
        "https://www.edrdg.org/wiki/index.php/JMdict-EDICT_Dictionary_Project",
        "Copyright (c) Electronic Dictionary Research and Development Group",
        License.CC_BY_SA_4_0
    ),
    TP(
        "SudachiDict",
        "Japanese dictionaries - SudachiDict",
        "https://github.com/WorksApplications/SudachiDict",
        "Copyright (c) SudachiDict authors",
        License.Apache2
    ),
    TP(
        "SKK-JISYO",
        "Japanese dictionaries - SKK-JISYO",
        "https://github.com/skk-dev/dict/blob/master/SKK-JISYO.L",
        """Copyright (c) 1988-1995, 1997, 1999-2014
Masahiko Sato <masahiko@kuis.kyoto-u.ac.jp>
Hironobu Takahashi <takahasi@tiny.or.jp>,
Masahiro Doteguchi, Miki Inooka,
Yukiyoshi Kameyama <kameyama@kuis.kyoto-u.ac.jp>,
Akihiko Sasaki, Dai Ando, Junichi Okukawa,
Katsushi Sato and Nobuhiro Yamagishi
NAKAJIMA Mikio <minakaji@osaka.email.ne.jp>
MITA Yuusuke <clefs@mail.goo.ne.jp>
SKK Development Team <skk@ring.gr.jp>""",
        License.GPL_V2
    ),
    TP(
        "Sour Gummy font",
        "Sour Gummy font - used in Christmas 2025 theme, modified so that the j doesn't look like an i",
        "https://github.com/eifetx/Sour-Gummy-Fonts",
        "Copyright 2018 The Sour Gummy Project Authors",
        License.OFL1_1
    ),
    TP(
        "Christmas 2025 theme",
        "Seasonal theme for Christmas 2025 (Gingerbread)",
        "https://zilluzion.art/",
        "Copyright (c) 2025 zilluzion",
        License.Proprietary
    ),
    TP(
        "RimeJNI",
        "Chinese input engine wrapper - RimeJNI",
        "https://github.com/AstroNot233/RimeJni",
        "Copyright (c) 2026 Astronot233",
        License.MIT
    ),
    TP(
        "RIME",
        "Chinese input engine - RIME",
        "https://rime.im/",
        "Copyright (c) 2014, RIME Developers",
        License.BSD3
    ),
    TP(
        "ClearFlow",
        "ClearFlow Layout",
        "https://clearflowkeyboard.github.io/",
        "Copyright (c) 2024-2026 ClearFlow Authors (Xiaojun Bi et al.)",
        License.PublicDomainClearflow
    )
)
