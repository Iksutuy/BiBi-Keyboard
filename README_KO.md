<div align="center">

<a id="top"></a>

<img src="images/new-design/icon_rounded.svg" width="112" height="112" alt="BiBi Keyboard Logo">

# BiBi Keyboard (비비 키보드)

**Android용 AI 스마트 음성 입력기**
<br/>
<sub>멀티 엔진 클라우드 인식 · 온디바이스 오프라인 모델 · AI 다듬기 및 AI 편집 · 크로스 IME 플로팅 볼</sub>

<p>
  <a href="https://bibi.brycewg.com"><strong>🌐 공식 웹사이트</strong></a> ·
  <a href="https://bibi.brycewg.com/docs/en/"><strong>📖 문서</strong></a> ·
  <a href="https://github.com/BryceWG/BiBi-Keyboard/releases"><strong>📦 다운로드</strong></a> ·
  <a href="https://play.google.com/store/apps/details?id=com.brycewg.asrkb.pro"><strong>▶️ Google Play (Pro)</strong></a> ·
  <a href="https://t.me/+UGFobXqi2bYzMDFl"><strong>💬 Telegram</strong></a>
</p>

<p>
  <a href="README.md">简体中文</a> | <a href="README_EN.md">English</a> | <a href="README_JA.md">日本語</a> | 한국어 | <a href="README_AR.md">العربية</a> | <a href="README_RU.md">Русский</a>
</p>

<p>
  <a href="https://github.com/BryceWG/BiBi-Keyboard/releases"><img src="https://img.shields.io/github/v/release/BryceWG/BiBi-Keyboard?sort=semver&style=flat&label=Release&color=2563EB" alt="Release"></a>
  <a href="https://github.com/BryceWG/BiBi-Keyboard/releases"><img src="https://img.shields.io/github/downloads/BryceWG/BiBi-Keyboard/total?style=flat&logo=github&label=Downloads&color=0EA5E9" alt="Downloads"></a>
  <a href="https://github.com/BryceWG/BiBi-Keyboard/stargazers"><img src="https://img.shields.io/github/stars/BryceWG/BiBi-Keyboard?style=flat&logo=github&label=Stars&color=F59E0B" alt="Stars"></a>
  <a href="https://www.android.com/"><img src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?style=flat&logo=android&logoColor=white" alt="Android 8.0+"></a>
  <a href="https://kotlinlang.org/"><img src="https://img.shields.io/badge/Kotlin-2.5-7F52FF?style=flat&logo=kotlin&logoColor=white" alt="Kotlin 2.5"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-Apache%202.0-10B981?style=flat" alt="Apache 2.0 License"></a>
  <a href="https://t.me/+UGFobXqi2bYzMDFl"><img src="https://img.shields.io/badge/Telegram-Community-26A5E4?style=flat&logo=telegram&logoColor=white" alt="Telegram Community"></a>
</p>

<p>
  <a href="#-화면-미리보기">화면 미리보기</a> ·
  <a href="#-핵심-기능">핵심 기능</a> ·
  <a href="#-엔진-및-생태계">엔진 및 생태계</a> ·
  <a href="#-빠른-시작">빠른 시작</a> ·
  <a href="#-oss-버전과-pro-버전">OSS vs Pro</a> ·
  <a href="#-기술-스택">기술 스택</a>
</p>

</div>

---

## 🩹 이 포크가 해결하는 문제점

이 저장소는 [Iksutuy/BiBi-Keyboard](https://github.com/Iksutuy/BiBi-Keyboard)에서 유지 관리하는 테스트 브랜치입니다(현재 테스트 빌드는 `5.0.0-beta.1-sui.1`이며, 업스트림 `5.0.0-beta.1` 변경 사항을 반영했습니다). 업스트림 BiBi Keyboard의 기능과 기본 동작을 유지하면서, BiBi + Fcitx5-Android(小企鹅) / 외부 SpeechRecognizer 조합을 실기기에서 사용할 때 가장 자주 겪는 세 가지 문제점에 대한 대응을 강화했습니다:

1. **백그라운드 음성이 시스템에 의해 무음 처리되어 스페이스 키를 길게 눌러도 파형이 없고 인식 결과도 나오지 않음**: BiBi가 백그라운드로 내려가 idle 상태가 되면 Android/MIUI가 while-in-use `RECORD_AUDIO` AppOps 정책에 따라 `AudioRecord`를 무음 처리합니다(로그에서 흔히 `App op 27 missing`, `AudioRecordImpl mute`가 보입니다). 이 포크는 `RecognitionService`가 녹음 전에 `FOREGROUND_SERVICE_TYPE_MICROPHONE` 포그라운드 상태로 전환하도록 했습니다. "Background Keep-Alive" 또는 "Enhanced keep-alive"가 켜져 있는 동안에는 이 포그라운드 상태가 세션을 넘어 유지되며, 꺼져 있으면 세션 단위로 해제됩니다. 함께 제공되는 Fcitx 포크도 SpeechRecognizer가 준비되었지만 유효한 오디오가 없을 때 AIDL 녹음으로 자동 폴백합니다.
2. **SUI 사용자가 "Enhanced keep-alive"를 사용할 수 없었음**: SUI는 관리자 앱이 없는 Magisk 모듈이므로 Porter의 Shizuku 백엔드가 "Porter / Shizuku를 사용할 수 없고 root도 감지되지 않음"이라고 잘못 보고합니다. 이 포크는 Shizuku API를 통해 SUI에 직접 연결합니다. SUI에서 이 앱에 shell 권한을 부여하면 백그라운드 설정 실행, 포그라운드 킵얼라이브 서비스 시작, 그리고 특권 워치독을 SUI 사용자 서비스로 바인딩할 수 있습니다. SUI를 사용할 수 있으면 SUI를 우선하므로, Magisk `su`도 설치된 기기가 실수로 root 경로를 타지 않습니다.
3. **킵얼라이브/워치독 수명 주기가 불안정했음**: SUI binder 초기화·재연결 경합, 워치독 복구 브로드캐스트에서 오래된 클라이언트 세대 경합, SUI shell 출력 블로킹/타임아웃 부재, 시스템이 백그라운드 FGS(포그라운드 서비스)를 명시적으로 거부한 뒤의 재시작 루프, 예기치 않은 타임아웃/소멸 후의 무제한 재시도 등의 문제를 수정했습니다. 특권 실행에 실패하면 일반 포그라운드 킵얼라이브로 폴백합니다.

적용 범위: Android 8.0 이상(테스트 빌드는 주로 64비트 ARM 대상). 테스트 APK는 이전 빌드와 동일한 테스트 서명 인증서를 사용하므로 덮어 설치할 수 있습니다. 이 포크는 기본 음성 인식 서비스, AIDL 프로토콜 및 업스트림의 기존 기능을 **변경하지 않습니다**. 전체 변경 사항, 검증 결과 및 알려진 제한은 [CHANGELOG_EN.md](CHANGELOG_EN.md), [v5.0.0-beta.1-sui.1 릴리스](https://github.com/Iksutuy/BiBi-Keyboard/releases/tag/v5.0.0-beta.1-sui.1), [PR #3](https://github.com/Iksutuy/BiBi-Keyboard/pull/3)을 참고하세요. P2 수명 주기 경로는 여전히 실기기에서 수동 검증이 필요합니다.

## 📱 화면 미리보기

<div align="center">
<img src="images/readme-showcase-en.png" width="100%" alt="BiBi Keyboard의 온보딩, 음성 키보드, 스마트 설정 화면">
<br/><br/>
<sub>
  <b>바로 사용 가능</b>(권한 설정 단계별 안내) &nbsp;·&nbsp;
  <b>말하면 입력</b>(마이크를 길게 눌러 말하기) &nbsp;·&nbsp;
  <b>스마트 강화</b>(인식·AI 다듬기·기록 관리)
</sub>
</div>

## ✨ 핵심 기능

<table>
<tr>
<td width="50%" valign="top">

### 🎙️ 멀티 엔진 음성 인식

- **유연한 녹음 트리거**: 다양한 녹음 방식을 지원하며 **VAD** 무음 자동 정지와 실시간 스트리밍 출력을 제공합니다.
- **클라우드 + 오프라인 듀얼 트랙**: **14+개 클라우드 ASR 서비스**와 **7+종 로컬 오프라인 모델**로 정확도, 지연 시간, 프라이버시를 균형 있게 제공합니다.
- **기본 + 백업 전환**: 네트워크가 불안정할 때도 백업 엔진 자동 전환과 상주 로컬 모델로 안정적으로 동작합니다.
- **오디오 캐시 및 재실행**: 기록에 오디오를 로컬 캐시해 언제든 재인식하거나 AI로 다시 다듬을 수 있습니다.

</td>
<td width="50%" valign="top">

### 🤖 AI 후처리 및 다국어 번역

- **LLM 텍스트 다듬기**: 오타 수정, 문장부호 복원, 어조 다듬기를 자동 처리하며 사용자 지정 프롬프트도 지원합니다.
- **AI 음성 편집**: 플로팅 볼과 전용 편집 화면에서 음성 명령으로 기존 텍스트를 고쳐 쓰거나 조정·정리할 수 있습니다.
- **인식 결과 번역**: 인식·보정 결과를 **Foxlet 오프라인 번역** 또는 온라인 번역 엔진으로 목표 언어에 맞게 번역해 바로 입력합니다.
- **채팅 최적화**: 인식 완료 후 자동 Enter 전송과 문장 끝 문장부호·이모지 정리를 지원합니다.

</td>
</tr>
<tr>
<td width="50%" valign="top">

### 🫧 플로팅 볼 및 생태계 연동

- **크로스 IME 플로팅 볼**: 다른 키보드를 사용 중에도 음성 입력 후 자동 삽입하며 다양한 특수 앱과 호환됩니다.
- **[IME Bridge 모듈](https://bibi.brycewg.com/docs/en/advanced/ime-bridge)**: LSPosed / LSPatch 확장을 통해 서드파티 입력기 내부에서 직접 녹음, 텍스트 입력, 클립보드 동기화를 수행합니다.
- **외부 입력기 연동**: 수정된 **[Fcitx5-Android(小企鹅)](https://github.com/BryceWG/fcitx5-android-bibi-keyboard)**, **[Trime(同文)](https://github.com/BryceWG/trime-bibi-keyboard)**, **[CyIME](https://github.com/BryceWG/CyIME-BiBi-Keyboard)** 를 지원하며 Android 표준 `SpeechRecognizer` / AIDL 인터페이스도 제공합니다([SpeechRecognizer 테스트 도구](https://github.com/BryceWG/SpeechRecognizer-Tester)).

</td>
<td width="50%" valign="top">

### 🎨 모던 UI 및 세밀한 맞춤 설정

- **Material 3 / Miuix 스타일**: Jetpack Compose 기반으로 Monet 다이나믹 컬러와 Miuix 스타일을 모두 지원합니다.
- **자유로운 레이아웃 및 클립보드**: 키 풀 시각적 편집, 앱 내 클립보드 기록, **SyncClipboard** 양방향 동기화를 지원합니다.
- **다국어 및 설정 이전**: 중국어 간체/번체, English, 日本語, العربية UI를 지원하며 설정을 원탭으로 내보내고 복원할 수 있습니다.

</td>
</tr>
</table>

## 🧩 엔진 및 생태계

BiBi Keyboard는 클라우드 API, 온디바이스 추론 모델, 텍스트 후처리 파이프라인을 하나의 앱에서 통합 관리합니다.

- **설정 없는 무료 체험**: 내장된 **SiliconFlow 무료 ASR / LLM 서비스** 덕분에 API 키 없이도 바로 시작할 수 있습니다.
- **폭넓은 클라우드 및 오프라인 구성**: 저지연 스트리밍 엔진, 다국어 LLM 전사, 완전 오프라인 온디바이스 추론을 지원합니다.

<details>
<summary><strong>지원 ASR 엔진, 로컬 모델 및 연동 서비스 전체 보기 (클라우드 14 + 로컬 7)</strong></summary>

| 분류 | 지원 항목 | 스트리밍 | 주요 용도 |
| --- | --- | :---: | --- |
| **클라우드 ASR (중국계)** | SiliconFlow(내장 무료) / Volcengine / Alibaba Qianwen / Tencent Cloud / Zhipu GLM / StepAudio / Xiaomi MiMo / DeepSeek | 일부 지원 | 중국어 고빈도 입력, 저지연, 실시간 인식 |
| **클라우드 ASR (글로벌)** | OpenAI(호환 엔드포인트 포함) / OpenRouter / ElevenLabs / Gemini / Soniox / Cohere | 일부 지원 | 다국어 입력, 글로벌 라우팅, Realtime 스트리밍 |
| **로컬 오프라인 모델** | SenseVoice / FunASR Nano / Qwen3-ASR / Parakeet / GigaAM / FireRedASR V2 / X-ASR | 일부 지원 | 오프라인 사용, 프라이버시 우선, 로컬 의사 스트리밍 |
| **음성 활동 감지 (VAD)** | VAD | — | 스마트 무음 자동 정지 및 불필요한 전송 감소 |
| **번역 서비스** | Foxlet(오프라인) / Microsoft / Tencent / Volcengine / Bilibili / Google | — | 다국어 입력, 인식 후 자동 번역 입력 |
| **클립보드 동기화** | SyncClipboard (자체 또는 호환 서버 필요) | — | 기기 간 클립보드 업로드/가져오기 및 앱 내 기록 |

> 전체 설정 방법은 [ASR 공급자 구성 가이드](https://bibi.brycewg.com/docs/en/getting-started/asr-providers.html)를 참고하세요.

</details>

## 🚀 빠른 시작

### 1. 다운로드 및 설치

- **OSS 버전**: [GitHub Releases](https://github.com/BryceWG/BiBi-Keyboard/releases)에서 기기 ABI에 맞는 APK를 다운로드합니다. `arm64-v8a`는 일반 기기용, `armeabi-v7a`는 구형 32비트 기기용입니다(32비트 빌드에서는 오프라인 인식을 지원하지 않습니다).
- **Pro 버전**: [Google Play 스토어](https://play.google.com/store/apps/details?id=com.brycewg.asrkb.pro)에서 **"BiBi Keyboard Pro"**를 검색해 구매 및 설치할 수 있습니다.

### 2. 입력기 활성화

`설정 → 시스템 → 언어 및 입력 → 가상 키보드 → 키보드 관리`에서 **BiBi Keyboard**를 활성화하고 전환합니다.

### 3. 음성 인식 방식 선택

첫 실행 온보딩에서는 용도에 맞는 세 가지 시작 경로를 제공합니다:

| 경로 | 권장 엔진 | 특징 |
| --- | --- | --- |
| ⭐ **설정 없이 바로 시작** | **SiliconFlow (내장 무료)** | 가입이나 API 키 입력 없이 설치 직후 바로 사용 |
| ⚡ **실시간 스트리밍** | **Volcengine / Qianwen / Soniox** | 말하는 즉시 저지연으로 실시간 텍스트 표시 |
| 🔒 **오프라인 및 프라이버시** | **SenseVoice / FunASR Nano / X-ASR** | 모델이 기기 내부에서 동작하며 오디오를 외부로 전송하지 않음 |

### 4. 권한 설정

홈 화면의 **원탭 설정 진행 가이드** 안내에 따라 필요한 권한을 허용하세요:

<details>
<summary><strong>시스템 요구 사항 및 권한 상세 보기</strong></summary>

- **시스템 요구 사항**: Android 8.0 (API 26) 이상. 기본 설치 약 20 MB이며, 로컬 모델 사용 시 100 MB – 1 GB의 추가 저장 공간이 필요합니다.

| 권한 / 모듈 | 용도 | 필수 여부 |
| --- | --- | :---: |
| 마이크 (`RECORD_AUDIO`) | 음성 인식을 위한 오디오 녹음 | 필수 |
| 다른 앱 위에 표시 (`SYSTEM_ALERT_WINDOW`) | 다른 키보드 위에 플로팅 볼 표시 | 플로팅 볼 사용 시 필수 |
| 접근성 서비스 (`Accessibility`) | 플로팅 볼 인식 결과를 입력란에 자동 삽입 | 플로팅 볼 사용 시 선택(IME Bridge로 대체 가능) |
| 배터리 최적화 제외 | 플로팅 볼과 백그라운드 서비스 안정성 유지 | 권장 |
| LSPosed / LSPatch (선택) | IME Bridge 모듈을 통해 서드파티 입력기와 깊이 연동 | 선택 |

</details>

## 💎 OSS 버전과 Pro 버전

**BiBi Keyboard OSS**는 Apache 2.0 라이선스 아래 완전 오픈소스로 공개되어 있으며 음성 인식, 로컬 모델, AI 다듬기, 플로팅 볼, 번역 등 핵심 기능을 모두 제공합니다.
**BiBi Keyboard Pro**(Google Play 1회 구매 **$5.49 / ¥36**, 패키지명 `com.brycewg.asrkb.pro`, OSS 버전과 공존 가능)는 음성 입력을 많이 사용하는 파워 유저를 위한 효율 기능을 제공하며, 일부 Pro 기능은 향후 OSS 버전에도 순차적으로 공개될 예정입니다([로드맵 안내 보기](https://github.com/BryceWG/BiBi-Keyboard/issues/132#issuecomment-6263138716)).

| 기능 | OSS | Pro |
| --- | :---: | :---: |
| 음성 인식, 20+ 클라우드/로컬 모델, AI 다듬기 및 번역 | ✅ | ✅ |
| 플로팅 볼, IME Bridge, AIDL / Fcitx5 / Trime 연동 | ✅ | ✅ |
| 연속 말하기 모드(연속 발화) | — | ✅ |
| 핫워드 관리, 유사 발음 치환 및 자동 학습 | — | ✅ |
| 앱별 프롬프트, AI 어시스턴트 음성 명령 및 입력 컨텍스트 인식 | — | ✅ |
| 중국어 번체 변환 및 실행 순서 지정 정규식 후처리 | — | ✅ |
| 전방향 커서 제스처, AMOLED/키 색상 및 WebDAV 자동 백업 | — | ✅ |

📖 자세한 내용은 [Pro 기능](https://bibi.brycewg.com/docs/en/pro/features.html) 및 [OSS vs Pro 비교](https://bibi.brycewg.com/docs/en/pro/comparison.html)에서 확인하세요.

## 🛠️ 기술 스택

| 계층 | 기술 |
| --- | --- |
| **언어 및 비동기** | Kotlin 2.5 · Kotlin Coroutines · kotlinx.serialization |
| **Android 플랫폼** | Compile SDK 37 · Target SDK 36 · Min SDK 26 (Android 8.0+) |
| **UI 및 테마** | Jetpack Compose · Material Design 3 (Monet) · Miuix |
| **네트워크 및 동기화** | OkHttp 5.5 · SyncClipboard · WebDAV |
| **온디바이스 추론** | sherpa-onnx · TEN-VAD · Foxlet Translate |

## 📈 Star History

<a href="https://www.star-history.com/?type=date&legend=top-left&repos=BryceWG%2FBiBi-Keyboard">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/chart?repos=BryceWG/BiBi-Keyboard&type=date&theme=dark&legend=top-left&sealed_token=Qzk3vW5gzhrFU38x3S-wQ2YRnP03Q4pKh5p4GSqlL0Y9Lq2CX8eCvAK8C_-K08ofqKJV5xmmXgEIzM48LKBX8Ptp41I_7sKYlE33OcG_bFxIit_u3jIvtw" />
    <source media="(prefers-color-scheme: light)" srcset="https://api.star-history.com/chart?repos=BryceWG/BiBi-Keyboard&type=date&legend=top-left&sealed_token=Qzk3vW5gzhrFU38x3S-wQ2YRnP03Q4pKh5p4GSqlL0Y9Lq2CX8eCvAK8C_-K08ofqKJV5xmmXgEIzM48LKBX8Ptp41I_7sKYlE33OcG_bFxIit_u3jIvtw" />
    <img alt="Star History Chart" src="https://api.star-history.com/chart?repos=BryceWG/BiBi-Keyboard&type=date&legend=top-left&sealed_token=Qzk3vW5gzhrFU38x3S-wQ2YRnP03Q4pKh5p4GSqlL0Y9Lq2CX8eCvAK8C_-K08ofqKJV5xmmXgEIzM48LKBX8Ptp41I_7sKYlE33OcG_bFxIit_u3jIvtw" />
  </picture>
</a>

## ☕ 지원 및 감사의 말

프로젝트가 도움이 되었다면 **Star ⭐️**를 눌러 주시거나 [Telegram 그룹](https://t.me/+UGFobXqi2bYzMDFl)에 참여해 주세요. 커피 한 잔 후원이나 Pro 버전 구매로도 개발을 응원하실 수 있습니다:

<details>
<summary><strong>WeChat 후원 QR 코드</strong></summary>

<div align="center">
<br/>
<img src="images/wechat.jpg" alt="WeChat 후원 QR 코드" width="240"/>
<br/>
<sub>WeChat으로 스캔하여 후원</sub>
</div>

</details>

다음 오픈소스 프로젝트와 기여자분들께 감사드립니다:

- [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) — 오프라인 음성 인식을 위한 로컬 ASR 추론 엔진 지원
- [TEN-VAD](https://github.com/TEN-framework/ten-vad) — 고정밀 음성 활동 감지(VAD) 모델 지원
- [SyncClipboard](https://github.com/Jeric-X/SyncClipboard) — 클립보드 동기화 백엔드 프로토콜 지원(별도 서버 필요)
- [Phosphor](https://github.com/phosphor-icons/homepage) — 앱 내 대부분의 아이콘 제공
- [miuix](https://github.com/compose-miuix-ui/miuix) — Miuix 스타일 Compose UI 및 설정 컴포넌트 제공
- [WaveLineView](https://github.com/Jay-Goo/WaveLineView) — 매끄러운 녹음 파형 애니메이션 구현 영감 제공
- [foxlet-translate](https://github.com/yinvoke/foxlet-translate) — 온디바이스 오프라인 번역 엔진 지원
- *Completion Project* 아이콘 팩 제작자 **NURKE(南㲺)** 님께서 새 앱 아이콘을 디자인해 주셨습니다

## 📄 라이선스

이 프로젝트는 **[Apache 2.0 라이선스](LICENSE)** 로 공개되어 있으며, 저작권 및 라이선스 고지를 유지하는 조건으로 자유롭게 사용, 수정 및 배포할 수 있습니다.

<div align="center">

<sub>Made with ❤️ by BryceWG · <a href="#top">맨 위로 ↑</a></sub>

</div>
