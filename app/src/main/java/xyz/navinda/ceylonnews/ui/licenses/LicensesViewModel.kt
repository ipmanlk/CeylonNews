package xyz.navinda.ceylonnews.ui.licenses

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn

/** One bundled licence text. */
data class LicenseDocument(val title: String, val body: String)

/** Reads the licence texts bundled in the app's assets. */
@HiltViewModel
class LicensesViewModel @Inject constructor(@ApplicationContext private val context: Context) :
    ViewModel() {
    val licenses: StateFlow<List<LicenseDocument>> = flow {
        emit(readLicenses())
    }.flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private fun readLicenses(): List<LicenseDocument> {
        val files = context.assets.list(LICENSES_DIR)?.sorted().orEmpty()
        return files.map { file ->
            LicenseDocument(
                title = licenseTitle(file),
                body = context.assets.open("$LICENSES_DIR/$file")
                    .bufferedReader()
                    .use { it.readText() }
            )
        }
    }

    internal companion object {
        const val LICENSES_DIR = "licenses"

        /** A readable title; RE2/J keeps its own spelling instead of "Re2j Bsd". */
        fun licenseTitle(file: String): String {
            if (file == "re2j_bsd.txt") return "RE2/J (BSD)"
            return file
                .substringBeforeLast('.')
                .split('_')
                .joinToString(" ") { part ->
                    part.replace(Regex("(?<=[A-Za-z])(?=\\d)"), " ")
                        .replaceFirstChar { it.uppercase() }
                }
        }
    }
}
