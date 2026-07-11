# Testing

## Overview

The Android codebase has minimal test coverage. Primary testing infrastructure exists but is largely unused scaffold from the original template.

## Test Frameworks

| Framework | Purpose | Location |
|-----------|---------|----------|
| JUnit 4 | Unit tests | `app/src/test/` |
| AndroidX Test | Instrumented tests | `app/src/androidTest/` |
| Espresso | UI testing | `app/src/androidTest/` |
| Compose Testing | Compose UI tests | `app/src/androidTest/` |

## Test Locations

```
Catbird/app/src/
├── test/                    # Unit tests (JVM)
│   └── java/
└── androidTest/             # Instrumented tests (device/emulator)
    └── java/
        └── com/example/compose/jetchat/
            ├── Utils.kt
            ├── UserInputTest.kt
            ├── ConversationTest.kt
            └── NavigationTest.kt
```

## Existing Tests

### Instrumented Tests (androidTest)
Located in `com.example.compose.jetchat` package (from JetChat template):

- **ConversationTest.kt** - Tests conversation screen Compose UI
- **NavigationTest.kt** - Tests navigation between screens
- **UserInputTest.kt** - Tests user input composables
- **Utils.kt** - Test utilities

### Notable Gap
Tests are from the original JetChat template scaffold. No tests exist for:
- Petrel/AT Protocol integration
- MLS functionality
- Blue.catbird.* actual implementation
- Authentication flows

## Running Tests

```bash
# Unit tests
./gradlew test

# Instrumented tests (requires emulator or device)
./gradlew connectedAndroidTest

# Specific test class
./gradlew testDebugUnitTest --tests "*.SomeTest"
```

## Recommendations

1. **Priority: Auth testing** - No tests for session management
2. **MLS integration tests** - MLSFFI bindings need verification
3. **API client tests** - Petrel lexicons are generated but untested
4. **UI tests** - Scaffold exists, needs real implementation

## Coverage

**Current state:** Minimal (template tests only)
**Critical gaps:**
- [ ] Authentication/session management
- [ ] MLS service layer
- [ ] Network/API client
- [ ] State management

---
*Generated: 2026-01-30*
