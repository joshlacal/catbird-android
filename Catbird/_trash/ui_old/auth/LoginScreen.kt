package blue.catbird.ui.auth

import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import blue.catbird.data.auth.AuthState
import blue.catbird.ui.components.CatbirdButton
import blue.catbird.ui.components.CatbirdButtonStyle
import blue.catbird.ui.components.CatbirdContentPane
import blue.catbird.ui.components.CatbirdTextField
import blue.catbird.ui.theme.CatbirdTheme
import kotlinx.coroutines.launch

@Composable
fun LoginScreen(
  onAuthSuccess: () -> Unit,
  viewModel: AuthViewModel = hiltViewModel()
) {
  val authState by viewModel.authState.collectAsState()
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  var handle by remember { mutableStateOf("") }
  val spacing = CatbirdTheme.spacing

  val isLoading = authState is AuthState.Loading
  val errorMessage = (authState as? AuthState.AuthenticationFailed)?.error

  // Navigate to conversation list when authenticated
  LaunchedEffect(authState) {
    if (authState is AuthState.Authenticated) {
      onAuthSuccess()
    }
  }

  fun doLogin() {
    if (handle.isBlank()) return
    scope.launch {
      val authUrl = viewModel.beginLogin(handle.trim())
      if (authUrl != null) {
        val intent = CustomTabsIntent.Builder().build()
        intent.launchUrl(context, Uri.parse(authUrl))
      }
    }
  }

  CatbirdContentPane(
    modifier = Modifier.fillMaxSize(),
    maxWidth = 520.dp,
  ) {
    Column(
      modifier = Modifier
        .fillMaxSize()
        .padding(horizontal = spacing.xxxLarge),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.Center,
    ) {
      Text(
        text = "Catbird",
        style = MaterialTheme.typography.headlineLarge,
        color = MaterialTheme.colorScheme.primary,
      )

      Spacer(modifier = Modifier.height(spacing.small))

      Text(
        text = "Secure messaging for Bluesky",
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
      )

      Spacer(modifier = Modifier.height(spacing.xxxLarge + spacing.large))

      CatbirdTextField(
        value = handle,
        onValueChange = { handle = it },
        label = { Text("Handle or email") },
        singleLine = true,
        enabled = !isLoading,
        keyboardOptions = KeyboardOptions(
          keyboardType = KeyboardType.Email,
          imeAction = ImeAction.Go,
        ),
        keyboardActions = KeyboardActions(
          onGo = { doLogin() },
        ),
        modifier = Modifier.fillMaxWidth(),
      )

      Spacer(modifier = Modifier.height(spacing.large))

      CatbirdButton(
        text = "Sign in with Bluesky",
        onClick = { doLogin() },
        enabled = handle.isNotBlank() && !isLoading,
        modifier = Modifier.fillMaxWidth(),
        style = CatbirdButtonStyle.Primary,
        leadingIcon = if (isLoading) {
          {
          CircularProgressIndicator(
            modifier = Modifier.size(20.dp),
            strokeWidth = 2.dp,
            color = MaterialTheme.colorScheme.onPrimary,
          )
          }
        } else {
          null
        },
      )

      if (errorMessage != null) {
        Spacer(modifier = Modifier.height(spacing.large))
        Text(
          text = errorMessage,
          color = MaterialTheme.colorScheme.error,
          style = MaterialTheme.typography.bodySmall,
          textAlign = TextAlign.Center,
          modifier = Modifier.fillMaxWidth(),
        )
      }
    }
  }
}
