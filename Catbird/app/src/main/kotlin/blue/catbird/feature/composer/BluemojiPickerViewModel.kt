package blue.catbird.feature.composer

import androidx.lifecycle.ViewModel
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.bluemoji.BluemojiCatalog
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class BluemojiPickerViewModel
    @Inject
    constructor(
        val catalog: BluemojiCatalog,
        val auth: AuthRepository,
    ) : ViewModel()
