# CokacRemote → dagachy-remote 기능 이식 계획

기준 문서: `~/tools/cokactail/docs/IMPROVEMENTS.md` (CokacRemote 1.4.10)
대상: `dagachy-remote` (TailRemote v2.5.0 기반, 커밋 `f26fd49`)

## 1. 대조 결과 (소스 기준)

| # | 문서 항목 | dagachy 현재 상태 | 판정 |
|---|---|---|---|
| 1 | 원격 비밀번호 필수 (Argon2id), 미설정 시 모든 접근 거부 | 없음 (Tailscale 신원 + 직접 모드 passcode만 존재) | 미구현 |
| 2 | 세션 tailnet 주소 묶기, 유휴 만료, 로그아웃·비번 변경 시 취소 | 없음 | 미구현 |
| 3 | 접속 기록 로그 (`access.log`, 반복 실패 묶음, 보관 파일) | 없음 | 미구현 |
| 4 | 외부 요청 제한 (64KB, 수 초, 리다이렉트 금지) | `PeerDiscovery`에 타임아웃만 있음, 크기·리다이렉트 제한 없음 | 부분 |
| 5 | 미디어 UDP 소켓 Tailscale 인터페이스 고정 | 인터페이스 바인딩 없음 | 미구현 |
| 6 | 평문 직접 연결(LAN/VPN) 모드 제거 | `DirectNetwork*.swift`, `ServerDirectAuth.swift` 존재 | 제거 필요 |
| 7 | Caps Lock 입력 소스 전환 (직접 요청) | 없음 | 미구현 |
| 8 | 완전한 HID 키 이벤트 (Fn 조합 보존) | 없음 | 미구현 |
| 9 | 강제 종료 `⌥⌘⎋` (HID 경로) | 없음 | 미구현 |
| 10 | 웹 이름 없는 키·미디어 키 전달 | 부분 | 부분 |
| 11 | 연결 끊김 시 눌린 키 해제 (미디어 키 포함) | 일반 키는 `releaseHeld` 있음, 미디어 키 없음 | 부분 |
| 12 | 입력 소스 전환 중 화면·포인터 멈춤 방지 | 없음 | 미구현 |
| 13 | 오디오 패킷 1200바이트 | `TAILRTC_AUDIO_MAX_PAYLOAD 1200u` 이미 존재 | 완료 (작업 없음) |
| 14 | 폴더 드롭 일부 실패 보고 | 없음 | 미구현 |
| 15 | macOS 전용 (Windows·Linux 호스트 제거) | `windows/`, `linux/`, `build-windows.yml` 존재 | 제거 필요 |
| 16 | 자동 업데이트 제거 | `Updater*.swift` 존재 | 제거 필요 |
| 17 | 로그인 창 원격 접속 | 해당 없음 (macOS 소스에 없음) | 해당 없음 |
| 18 | CLI `start / password / log / status / stop` | `CLI.swift` 있음, `password`·`log` 없음 | 부분 |

## 2. 전문가·도구 필요 항목

- **macOS Swift/AppKit 전문가**: HID 이벤트(`CGEvent`/IOHID), TIS 입력 소스 전환, 강제 종료 경로 — 권한 및 샌드박스 동작 검증 필요.
- **보안 검토**: 비밀번호 검증 흐름, 세션·쿠키 수명, 로그 내용(비밀번호·토큰 미기록) 확인.
- **Xcode 설치 (필수)**: 현재 `/Library/Developer/CommandLineTools`만 있어 XCTest 모듈이 없음 → `swift test` 실행 불가. Xcode 설치 전까지는 빌드 검증과 HTTP 수준의 직접 확인만 가능.
- **mbedTLS 3**: 번들 빌드 스크립트 결과가 헤더 누락으로 실패해 `brew install mbedtls@3`로 대체 (`TAILRTC_MBEDTLS_PREFIX` 지정). CMake는 `brew install cmake`로 설치.

## 3. 진행 순서

1. 제거 작업: Windows/Linux 호스트, 자동 업데이트 (독립적, 위험 낮음)
2. 입력: Caps Lock 입력 소스 전환, HID 이벤트, 강제 종료, 미디어 키 해제, 전환 중 비차단
3. 폴더 드롭 실패 보고
4. 외부 요청 제한 (64KB, 리다이렉트 금지) + 미디어 소켓 인터페이스 고정
5. 직접 연결 모드 제거
6. 원격 비밀번호 (Argon2id) + 세션 묶기·만료 + 접속 기록 로그 + CLI `password`·`log`
7. 빌드 검증, HTTP 수준 동작 테스트, 문서(README·CHANGELOG) 갱신

## 4. 결정 사항 (기본값으로 진행, 바꾸려면 알려줄 것)

- 제품 이름은 TailRemote 그대로 둔다. 번들 ID·CLI 이름 변경은 하지 않는다.
- 버전은 v2.5.0 다음 단계로 표기하지 않고 CHANGELOG에 "Unreleased"로 기록한다.
- 제거 작업은 git 이력에 남으므로 되돌릴 수 있다.
