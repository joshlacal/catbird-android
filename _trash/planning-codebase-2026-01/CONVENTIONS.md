# Coding Conventions

## Languages

| Language | Version | Usage |
|----------|---------|-------|
| Kotlin | 1.9.x | Primary app code |
| Java | 11+ | Interop, generated code |
| TOML | - | Gradle version catalogs |

## Naming Patterns

### Files
- Kotlin classes: PascalCase matching class name (`KeyStoreManager.kt`)
- Package structure: `blue.catbird.*` domain-reversed

### Classes and Types
- ViewModels: `*ViewModel` suffix
- Composables: PascalCase, descriptive (`ProfileScreen`, `JumpToBottomButton`)
- Data classes: Model the domain (`Profile`, `Message`, `ConversationUiState`)

### Functions
- Composables: PascalCase (`@Composable fun ProfileScreen()`)
- Regular functions: camelCase
- Event handlers: `on*` prefix (`onNavIconPressed`, `onMessageSent`)

### Variables
- Properties: camelCase
- Constants: SCREAMING_SNAKE_CASE
- State: descriptive of what it holds (`scrollState`, `uiState`)

## Code Style

### Formatting
- Indent: 4 spaces
- Max line length: ~120 characters
- Trailing commas: preferred in multi-line constructs

### Import Organization
```kotlin
// 1. Android/Androidx imports
// 2. Third-party (Hilt, Coil, etc.)
// 3. Project imports (blue.catbird.*)
// 4. Java stdlib
```

### Compose Patterns
```kotlin
// Modifier as first optional parameter
@Composable
fun ProfileScreen(
    modifier: Modifier = Modifier,
    viewModel: ProfileViewModel = hiltViewModel()
) {
    // Content
}

// State hoisting pattern
@Composable
fun ConversationContent(
    uiState: ConversationUiState,
    onMessageSent: (String) -> Unit,
    modifier: Modifier = Modifier
)
```

## Error Handling

- Use sealed classes for Result types
- Coroutine exception handling via `CoroutineExceptionHandler`
- Timber for logging errors

## Dependency Injection

- Hilt for DI throughout
- `@HiltViewModel` for ViewModels
- `@Inject constructor` for dependencies
- Modules in `di/` package

## Architecture Components

- Jetpack Compose for UI
- ViewModels with StateFlow for state
- Room for local persistence
- Retrofit/OkHttp for networking

---
*Generated: 2026-01-30*
