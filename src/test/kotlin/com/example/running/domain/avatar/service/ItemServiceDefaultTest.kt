package com.example.running.domain.avatar.service

import com.example.running.domain.avatar.entity.Item
import com.example.running.domain.avatar.entity.ItemType
import com.example.running.domain.avatar.repository.ItemCatalogRepository
import com.example.running.domain.avatar.repository.ItemRepository
import org.junit.jupiter.api.Test
import org.mockito.Mockito.*
import kotlin.test.assertEquals

class ItemServiceDefaultTest {
    @Test
    fun `a new default replaces the old one and duplicate slots require a known active choice`() {
        val repository = mock(ItemRepository::class.java)
        val service = ItemService(repository, mock(ItemCatalogRepository::class.java))
        val hair = ItemType(1, "HAIR")
        val cloth = ItemType(2, "CLOTH")
        val pants = ItemType(3, "PANT")
        `when`(repository.findActiveDefaults()).thenReturn(listOf(
            Item(10, hair, "New_Hair_01", "", "", 0),
            Item(20, cloth, "New_Cloth_01", "", "", 0),
            Item(21, cloth, "New_Cloth_10", "", "", 0),
            Item(30, pants, "New_Pant_01", "", "", 0),
            Item(31, pants, "New_Pant_03", "", "", 0),
        ))
        assertEquals(setOf(10L, 21L), service.getDefaultItems().map { it.id }.toSet())
    }
}
