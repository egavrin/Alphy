package com.alpha.assistant.memory

import android.database.sqlite.SQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.cloud.AiProvider
import com.alpha.assistant.data.SecureKeyStore
import org.junit.Assert.*
import org.junit.Test

/** Only v6 APIs. Run this fixture against the prior signed app, before installing its update. */
class CloudPolicySeedTest {
    @Test fun configureV6() {
        if (InstrumentationRegistry.getArguments().getString("fromVault") != "6") return
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefix = "synthetic-upgrade-dec21"
        val name = "$prefix-memory.db"
        val keys = SecureKeyStore(context,prefix,prefix)
        val account = MemoryRecipient(AiProvider.OPENAI,checkNotNull(keys.consentIdentity()))
        SQLiteDatabase.openDatabase(context.getDatabasePath(name).path,null,SQLiteDatabase.OPEN_READONLY)
            .use { assertEquals(6,it.version) }
        MemoryStore(context,name).use { store ->
            val restricted = store.list().single { it.text == "Personal statement" }
            val scope = store.changeCloudRule(store.cloudRules().version,MemoryArea.ME,null,
                CloudRule(CloudMode.AUTOMATIC,account),account)
            val rules = store.changeCloudRule(scope.version,MemoryArea.ME,restricted,CloudRule.device,account)
            assertEquals(CloudMode.DEVICE,rules.mode(restricted,account))
            assertEquals(CloudMode.AUTOMATIC,rules.accessFor(account))
        }
    }
}
