# Third-Party Software Notices and Information

This project contains code or incorporates components adapted from open-source software, as detailed below.

---

## PennyWise AI

* **Project:** PennyWise AI (pennywiseai-tracker)
* **Copyright:** © 2024–2026 Sarim Khan and Contributors
* **License:** GNU Affero General Public License v3.0 (AGPL-3.0)
* **Source Code:** https://github.com/sarim2000/pennywiseai-tracker

This application incorporates concepts, patterns, and code adaptations originally developed as part of PennyWise AI, including:
1. On-device LLM inference using Google LiteRT-LM, isolated service process architecture, and model download integrity verification (SHA-256).
2. The `:parser-core` module containing financial SMS, OTP, and bank notification parser logic, pattern definitions, and test suites, licensed under the GNU Affero General Public License v3.0. Original copyright headers and licenses are retained on all copied files.
3. The rules engine (`RuleEngine`, rule domain models, conditions, and actions in `com.campusfold.tracker.rules`) adapted from PennyWise AI's rule engine architecture.
4. UI component structures, design system tokens (Spacing, Dimensions, Material 3 rounded scales, color palettes, Balance card presentation, floating bottom navigation, and onboarding flow architecture) inspired by PennyWise AI's presentation layer.
5. The bank statement parser stack (`XlsxReader`, `StatementTableParser`, `PdfTextExtractor`, `PdfParserFactory`, `GPayPdfParser`, `PhonePePdfParser`, `PaytmPdfParser`, `SlicePdfParser`, and `IciciBankPdfParser` in `com.campusfold.tracker.statement`) adapted from PennyWise AI (`sarim2000/pennywiseai-tracker`), licensed under the GNU Affero General Public License v3.0 (AGPL-3.0).

Under the terms of the AGPL-3.0 license:
A copy of the GNU Affero General Public License v3.0 is available at https://www.gnu.org/licenses/agpl-3.0.html.

---

## SQLCipher for Android

* **Artifact:** `net.zetetic:sqlcipher-android:4.6.1`
* **Copyright:** © Zetetic LLC
* **License:** SQLCipher Community Edition BSD-style License (3-clause BSD-style)
* **Source & License:** https://github.com/sqlcipher/sqlcipher-android · https://www.zetetic.net/sqlcipher/license/

Used to provide AES-256 encrypted SQLite database storage for the local Room ledger.

---

## PdfBox-Android (including FontBox and Bouncy Castle)

* **Artifact:** `com.tom-roush:pdfbox-android:2.0.27.0`
* **Copyright:** © Tom Roush / The Apache Software Foundation
* **License:** Apache License, Version 2.0
* **Source:** https://github.com/TomRoush/PdfBox-Android

Bundled transitive components included with `pdfbox-android`:
* **Apache FontBox (`com.tom_roush.fontbox`):** Licensed under the Apache License, Version 2.0.
* **Bouncy Castle (`org.bouncycastle`):** © The Legion of the Bouncy Castle Inc., licensed under the MIT License (https://www.bouncycastle.org/licence.html).

---

## OpenCSV

* **Artifact:** `com.opencsv:opencsv:5.12.0`
* **Copyright:** © OpenCSV Contributors
* **License:** Apache License, Version 2.0
* **Source:** https://opencsv.sourceforge.net/

Used for RFC-4180 CSV and TSV bank statement parsing.

---

## LiteRT-LM Android

* **Artifact:** `com.google.ai.edge.litertlm:litertlm-android:0.16.1`
* **Copyright:** © Google LLC
* **License:** Apache License, Version 2.0
* **Source:** https://github.com/google-ai-edge/LiteRT-LM

Used for optional on-device LLM inference inside the isolated `:ai` service process.

---

## kotlinx-datetime

* **Artifact:** `org.jetbrains.kotlinx:kotlinx-datetime:0.7.1`
* **Copyright:** © JetBrains s.r.o. and Contributors
* **License:** Apache License, Version 2.0
* **Source:** https://github.com/Kotlin/kotlinx-datetime

---

## kotlinx-coroutines

* **Artifacts:** `org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0`, `org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0`
* **Copyright:** © JetBrains s.r.o. and Contributors
* **License:** Apache License, Version 2.0
* **Source:** https://github.com/Kotlin/kotlinx.coroutines

---

A copy of the Apache License, Version 2.0 is available at https://www.apache.org/licenses/LICENSE-2.0.
