package com.homebudget.app.domain.help

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HelpMenuTest {
    @Test
    fun everyNodeIdIsUnique() {
        val ids = HelpMenu.full.allNodeIds()
        assertEquals(ids.size, ids.toSet().size)
    }

    @Test
    fun everyTopicIsInExactlyOneNode() {
        val ids = HelpMenu.full.allTopicIds()
        assertEquals(ids.size, ids.toSet().size)
        assertEquals(ids, HelpMenu.root.allTopicIds())
    }

    @Test
    fun topLevelFollowsTheMainMenuAndEmptyGroupsAreLeftOut() {
        assertEquals(
            listOf("home", "transactions", "reports", "accounts", "settings"),
            HelpMenu.full.children.map { it.id },
        )
        assertEquals(listOf("transactions", "accounts", "settings"), HelpMenu.root.children.map { it.id })
    }

    @Test
    fun settingsSectionsFollowTheSettingsScreenOrder() {
        val settings = HelpMenu.full.child("settings")!!
        assertEquals(
            listOf("Financial setup", "Household management", "Financial operations and data", "Preferences and security", "Help and information"),
            settings.children.map { it.title },
        )
        assertEquals(
            listOf("Financial operations and data", "Preferences and security", "Help and information"),
            HelpMenu.root.child("settings")!!.children.map { it.title },
        )
        assertEquals(
            listOf("Repeating transactions", "Backup and data"),
            HelpMenu.resolve(listOf("settings", "settings.operations"))!!.children.map { it.title },
        )
    }

    @Test
    fun noShownGroupIsEmpty() {
        fun check(node: HelpNode) {
            assertFalse(node.id, node.isEmpty)
            node.children.forEach(::check)
        }
        HelpMenu.root.children.forEach(::check)
        assertTrue(HelpMenu.full.child("home")!!.isEmpty)
    }

    @Test
    fun prunedKeepsOrderAndDropsOnlyEmptyBranches() {
        val tree = HelpNode(
            "r", "R",
            children = listOf(
                HelpNode("a", "A", children = listOf(HelpNode("a1", "A1"))),
                HelpNode("b", "B", children = listOf(HelpNode("b1", "B1", topicIds = listOf("t1")), HelpNode("b2", "B2"))),
                HelpNode("c", "C", topicIds = listOf("t2")),
            ),
        ).pruned()
        assertEquals(listOf("b", "c"), tree.children.map { it.id })
        assertEquals(listOf("b1"), tree.child("b")!!.children.map { it.id })
    }

    @Test
    fun resolveFollowsAPathAndRejectsAnUnknownOne() {
        assertEquals("Accounts", HelpMenu.resolve(listOf("accounts"))!!.title)
        assertEquals(HelpMenu.root, HelpMenu.resolve(emptyList()))
        assertNull(HelpMenu.resolve(listOf("home")))
        assertNull(HelpMenu.resolve(listOf("nope")))
        assertNotNull(HelpMenu.resolve(listOf("settings", "settings.help")))
    }
}
