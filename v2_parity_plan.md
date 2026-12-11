# Đối chiếu Chuẩn OpenMausBot Bản Gốc (`/workspace/OpenMausBot`) → Native Android v2.1

Nguồn gốc: `milind-soni/OpenMausBot` v0.1.193 tại `/workspace/OpenMausBot`.

## 1. Bảng màu & Ngôn ngữ thiết kế chuẩn OpenMausBot (`src/styles.css`) — cho Agent 3
- Nền app (`--color-app`): `#121212`
- Thanh panel / sidebar (`--color-panel`): `#0E0E0E`
- Card / Composer (`--color-card`, `--color-composer`): `#1F1F1F` (viền `#2A2A2A`)
- Surface nổi (`--color-raised`): `#202020`, hover `#2C2C2C`, control `#282828`, hairline `#383838`
- Chữ chính (`--color-ink`): `#F5F5F5`, phụ `#F5F5F5A8`, mờ `#F5F5F591`
- Màu nhấn đặc trưng (`--color-accent`): `#1084FE` (viền `#459FFE`, chữ link `#7FC0FF`)
- Bong bóng tin nhắn người dùng (`--color-bubble-user`): `#5A5A5A`
- Trạng thái: Success `#38D591`, Warning `#FF9800`, Danger `#FF5667`

## 2. Chức năng cốt lõi của OpenMausBot bản gốc cần đồng bộ đầy đủ
| Tính năng bản gốc (`src/components/` & `server/`) | Trạng thái trên Android Native |
|---|---|
| **Team Agents & Group Rooms** (`bot-panel`, `room-panel`, `room-feed`, `@mention`) | Đã có (`AgentsScreen`, `ChatScreen`, `AgentRunner` hỗ trợ `@TênAgent` và chạy tuần tự phòng nhóm) |
| **Chat Composer + `/skill` picker** (`skill-burger`) | Agent 1 đã thêm xử lý `/skill` trong `AgentRunner`; Agent 3 có thể gắn nút chọn Skill nhanh cạnh ô nhập |
| **Shell Approval & Always-Allow rules** (`server/always-allow.ts`) | Agent 1 đã bổ sung `AlwaysAllowRule` vào `OpenMausFeaturesStore` + tự kiểm tra tiền tố lệnh trong `AgentRunner` |
| **About Me (Hồ sơ chủ nhân)** (`server/about-me.ts`) | Agent 1 đã bổ sung lưu & tự nạp vào system prompt của mọi Agent |
| **Memory, Tasks, Skills, Routines** (`routines`, `automations`) | Đã có đủ trong `OpenMausFeaturesStore` + `WorkspaceScreen` (4 sub-tab) |
| **Team Files (Trình duyệt file workspace)** (`team-files`) | Đã có API `listFiles`/`readFile`/`writeFile` trong `NativeShellExecutor`; Agent 3 có thể thêm tab Files trong Workspace |
| **Usage Tracking (Thống kê token/lượt gọi)** (`usage`) | Agent 1 đã bổ sung bảng `usage_logs` (`UsageRecord` + `UsageSummary`) tự ghi sau mỗi lượt gọi LLM |
| **Native Terminal & Termux Bootstrap** (kiểu AntiGem) | Đã có `AnsiTerminalEmulator`, `TerminalController`, `TermuxBootstrapManager` (`ai.mausbot`, `targetSdk=28`) |
