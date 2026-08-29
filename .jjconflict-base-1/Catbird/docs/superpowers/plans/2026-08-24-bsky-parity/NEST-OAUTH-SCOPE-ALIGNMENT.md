# Nest Progressive OAuth & Scope Rotation Alignment (Android)

**Date:** 2026-08-24
**Subject:** Alignment with Nest JIT Scope Rotation Architecture (iOS/Nest peer agreement)

---

### 1. Scope Strategy Alignment
- **Initial Core Scopes**: Android requests standard core read/write scopes on initial OAuth login.
- **JIT Progressive Scope Elevation**:
  - `identity:handle`: Requested JIT when the user triggers the handle change flow in `ChangeHandleDialog` / `AccountSettingsViewModel`.
  - `account:email?action=manage`: Requested JIT only when entering the email management/verification dialogs.
  - `account:status?action=manage`: Requested JIT only when entering account deactivation/deletion flows.
- **Excluded Features (Zero Scope Footprint)**:
  - App passwords: Out of scope (gateway-only client architecture).
  - Unused legacy session mutations: Excluded.

---

### 2. Nest Token Rotation Consumption
- Android consumes Nest's two-phase bearer rotation (`inactive candidate` -> `idempotent commit`) via `AndroidGatewaySessionStore` and `ConfidentialGatewayStrategy`.
- `granted_scopes` exposed by Nest's session payload will gate UI affordances dynamically (e.g. disabling sensitive email/handle change buttons until JIT elevation is granted).

---

### 3. Shared File Guardrail
- No edits will be made to `nest/` or `Petrel/` files from Android without explicit path reservation and mutual coordination.
