package com.sproutmemo.android.ui.navigation

import androidx.lifecycle.HasDefaultViewModelProviderFactory
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.MutableCreationExtras
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test

private class TestParamViewModel(val marker: String) : ViewModel() {
    var cleared: Boolean = false
        private set

    override fun onCleared() {
        cleared = true
    }
}

private class SecondSlotViewModel(val marker: String) : ViewModel() {
    var cleared: Boolean = false
        private set

    override fun onCleared() {
        cleared = true
    }
}

class SessionViewModelStoreOwnerTest {

    @Test
    fun `owner exposes default factory and creation extras and clears cached viewmodels`() {
        val markerKey = object : CreationExtras.Key<String> {}
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
                require(modelClass == TestParamViewModel::class.java)
                val marker = extras[markerKey] ?: "missing"
                return TestParamViewModel(marker) as T
            }
        }
        val extras = MutableCreationExtras().apply {
            set(markerKey, "session-app")
        }

        val owner = SessionViewModelStoreOwner(
            defaultViewModelProviderFactory = factory,
            defaultViewModelCreationExtras = extras
        )
        assertTrue(owner is HasDefaultViewModelProviderFactory)

        // ViewModelProvider(owner) delegates to HasDefaultViewModelProviderFactory rather than NewInstanceFactory.
        val first = ViewModelProvider(owner).get("k1", TestParamViewModel::class.java)
        assertEquals("session-app", first.marker)
        assertFalse(first.cleared)

        owner.clear()
        assertTrue(first.cleared)

        val second = ViewModelProvider(owner).get("k1", TestParamViewModel::class.java)
        assertEquals("session-app", second.marker)
        assertNotSame(first, second)
    }

    @Test
    fun `distinct slot keys prevent viewmodels from evicting each other in same session store`() {
        val owner = SessionViewModelStoreOwner(
            defaultViewModelProviderFactory = object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
                    return when (modelClass) {
                        TestParamViewModel::class.java -> TestParamViewModel("dash") as T
                        SecondSlotViewModel::class.java -> SecondSlotViewModel("notes") as T
                        else -> error("Unexpected class $modelClass")
                    }
                }
            }
        )
        val sessionKey = "0-u1-STUDENT"
        val dashKey = buildSessionViewModelKey(sessionKey, "dashboard")
        val notesKey = buildSessionViewModelKey(sessionKey, "note_list")

        val dashVm = ViewModelProvider(owner).get(dashKey, TestParamViewModel::class.java)
        val notesVm = ViewModelProvider(owner).get(notesKey, SecondSlotViewModel::class.java)

        assertFalse(dashVm.cleared)
        assertFalse(notesVm.cleared)
        assertEquals(dashVm, ViewModelProvider(owner).get(dashKey, TestParamViewModel::class.java))
        assertEquals(notesVm, ViewModelProvider(owner).get(notesKey, SecondSlotViewModel::class.java))

        owner.clear()
        assertTrue(dashVm.cleared)
        assertTrue(notesVm.cleared)
    }
}

