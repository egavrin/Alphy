package com.alpha.assistant.memory.connectors

import android.Manifest
import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.database.MatrixCursor
import android.net.Uri
import android.provider.CalendarContract.Events
import android.provider.ContactsContract.Contacts
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ConnectorReaderTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    // Failures to detect: an unscoped contact query, the wrong contact, a failed read that looks
    // like deletion, and data delivered after access is revoked.
    @Test fun onePickedContactRefreshesByItsLookupKey() = runBlocking {
        val picked = Uri.withAppendedPath(Contacts.CONTENT_URI, "42")
        val key = "synthetic%/key"
        val lookup = Contacts.CONTENT_LOOKUP_URI.buildUpon().appendPath(key).build()
        var name = "Synthetic contact"
        val reads = mutableListOf<Uri>()
        val reader = reader(Manifest.permission.READ_CONTACTS) { uri, columns ->
            reads += uri
            check(uri == picked || uri == lookup)
            check(columns.toSet() == setOf(Contacts.LOOKUP_KEY, Contacts.DISPLAY_NAME_PRIMARY))
            MatrixCursor(columns).apply {
                addRow(columns.map { if (it == Contacts.LOOKUP_KEY) key else name })
            }
        }
        val added = (reader.readPickedContact(picked) as ConnectorReadResult.Found).snapshot
        name = "Updated synthetic contact"
        val refreshed = (reader.refresh(added.source) as ConnectorReadResult.Found).snapshot
        assertEquals(added.source, refreshed.source)
        assertEquals(name, refreshed.label)
        assertEquals(listOf(picked, lookup), reads)
    }

    @Test fun onlySuccessfulEmptyCalendarReadReportsDeletion() = runBlocking {
        val source = ConnectorSource(ConnectorKind.CALENDAR_EVENT, "android.calendar:42")
        val missing = reader(Manifest.permission.READ_CALENDAR) { uri, columns ->
            assertEquals(Uri.withAppendedPath(Events.CONTENT_URI, "42"), uri)
            MatrixCursor(columns)
        }
        val unavailable = reader(Manifest.permission.READ_CALENDAR) { _, _ -> null }
        val denied = reader(null) { _, _ -> error("Read must not start") }
        var allowed = true
        val revoked = reader(Manifest.permission.READ_CALENDAR, { allowed }) { _, columns ->
            allowed = false
            MatrixCursor(columns)
        }
        assertEquals(ConnectorReadResult.Deleted, missing.refresh(source))
        assertEquals(ConnectorReadResult.Unavailable, unavailable.refresh(source))
        assertEquals(ConnectorReadResult.Denied, denied.refresh(source))
        assertEquals(ConnectorReadResult.Denied, revoked.refresh(source))
    }

    @Test fun contactPickerRejectsACollectionUri() = runBlocking {
        val reader = reader(null) { _, _ -> error("Collection read must not start") }
        assertEquals(ConnectorReadResult.Unavailable, reader.readPickedContact(Contacts.CONTENT_URI))
    }

    private fun reader(
        permission: String?,
        allowed: () -> Boolean = { true },
        query: (Uri, Array<String>) -> MatrixCursor?,
    ): ConnectorReader {
        val resolver = ContentResolver.wrap(object : ContentProvider() {
            override fun onCreate() = true

            override fun query(uri: Uri, projection: Array<String>?, selection: String?,
                               selectionArgs: Array<String>?, sortOrder: String?): MatrixCursor? =
                query(uri, checkNotNull(projection))

            override fun getType(uri: Uri): String? = null
            override fun insert(uri: Uri, values: ContentValues?): Uri? = error("Unexpected insert")
            override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?): Int =
                error("Unexpected update")
            override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?): Int = error("Unexpected delete")
        })
        return ConnectorReader(object : ContextWrapper(context) {
            override fun getContentResolver() = resolver
            override fun checkSelfPermission(name: String): Int =
                if (permission == name && allowed()) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED
        })
    }
}
