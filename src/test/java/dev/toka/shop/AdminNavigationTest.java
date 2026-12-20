package dev.toka.shop;

import cn.nukkit.Player;
import cn.nukkit.form.response.FormResponseSimple;
import dev.toka.i18n.Messages;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import java.nio.file.Files;
import java.util.*;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class AdminNavigationTest {
    @Test public void stallEntryIsHiddenWithoutModuleAndRevokedPermissionBlocksNavigation() throws Exception {
        Main plugin = mock(Main.class); ShopWindow ui = mock(ShopWindow.class); Player player = mock(Player.class);
        when(player.hasPermission("tokashop.admin")).thenReturn(true);
        when(plugin.messages()).thenReturn(new Messages(getClass().getClassLoader(), Files.createTempDirectory("admin-nav"), "zh-TW", ignored -> {}));
        when(ui.text(anyString(), any(Object[].class))).thenAnswer(c -> c.getArgument(0));
        var admin = new AdminWindow(plugin, ui);
        admin.open(player);
        @SuppressWarnings("unchecked") ArgumentCaptor<List<Runnable>> actions = ArgumentCaptor.forClass(List.class);
        verify(ui).menu(eq(player), anyString(), eq(""), anyList(), actions.capture());
        assertEquals(2, actions.getValue().size());
        when(player.hasPermission("tokashop.admin")).thenReturn(false);
        actions.getValue().get(1).run();
        verify(plugin, never()).catalogue();
    }

    @Test public void managementUsesStableIdEvenForAStallNamedForceAndRechecksPermission() throws Exception {
        Main plugin = mock(Main.class, CALLS_REAL_METHODS); Player player = mock(Player.class);
        var messages = Main.class.getDeclaredField("messages"); messages.setAccessible(true);
        messages.set(plugin, new Messages(getClass().getClassLoader(), Files.createTempDirectory("stall-nav"), "zh-TW", ignored -> {}));
        Stalls service = mock(Stalls.class); StallBook book = mock(StallBook.class);
        var field = Main.class.getDeclaredField("stalls"); field.setAccessible(true); field.set(plugin, service);
        when(service.book()).thenReturn(book);
        Stall stall = new Stall("stable-id", UUID.randomUUID(), "owner", "force"); when(book.byId(stall.id)).thenReturn(stall);
        plugin.manageStall(player, stall.id, "close"); verify(book, never()).save(any());
        when(player.hasPermission("tokashop.admin")).thenReturn(true);
        when(plugin.getLogger()).thenReturn(mock(cn.nukkit.plugin.PluginLogger.class));
        plugin.manageStall(player, stall.id, "close"); assertTrue(stall.locked); verify(book).save(stall); verify(service).signText(stall);
        stall.owed.put("pending", 1L);
        plugin.manageStall(player, stall.id, "remove"); verify(book, never()).remove(any());
    }
}