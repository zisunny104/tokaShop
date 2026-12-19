package dev.toka.shop;

import cn.nukkit.Player;
import cn.nukkit.event.player.PlayerFormRespondedEvent;
import cn.nukkit.form.response.FormResponse;
import cn.nukkit.form.window.FormWindow;
import cn.nukkit.form.window.FormWindowCustom;
import dev.toka.i18n.Messages;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class ShopFlowTest {
    private Product product() { return new Product("STONE", "stone", 0, "Building", "Stone", "stone", "", 0, 64, 640, 320, null, Map.of("zh-TW", "石頭"), Map.of()); }
    private Messages messages() throws Exception { return new Messages(getClass().getClassLoader(), Files.createTempDirectory("shop-flow"), "zh-TW", ignored -> {}); }
    private void messages(Main plugin) throws Exception { var field = Main.class.getDeclaredField("messages"); field.setAccessible(true); field.set(plugin, messages()); }

    @Test public void quotesDetectChangesOnTheTradedSide() {
        Product p = product();
        var buy = new TradeQuote(p, true, 2);
        assertTrue(buy.matches(p, 2));
        assertFalse(buy.matches(p.withPrices(700, 320), 2));
        assertFalse(buy.matches(p, 3));
        assertFalse(buy.matches(p.withPrices(-1, 320), 2));
        assertFalse(buy.matches(null, 2));
        assertTrue(buy.matches(p.withPrices(640, 400), 2));
        var sell = new TradeQuote(p, false, 2);
        assertFalse(sell.matches(p.withPrices(640, 300), 2));
        assertTrue(sell.matches(p.withPrices(700, 320), 10));
    }

    @Test public void managementPermissionDoesNotGrantTrading() throws Exception {
        Main plugin = mock(Main.class, CALLS_REAL_METHODS); messages(plugin);
        Player player = mock(Player.class);
        when(player.hasPermission("tokashop.admin")).thenReturn(true);
        assertTrue(plugin.requireAccess(player)); assertFalse(plugin.requireUse(player));
        plugin.buy(player, "STONE", 1, false); plugin.sell(player, "STONE", 1);
        verify(player, never()).getInventory();
        when(player.hasPermission("tokashop.admin")).thenReturn(false);
        when(player.hasPermission("tokashop.stall")).thenReturn(true);
        assertTrue(plugin.requireAccess(player)); assertFalse(plugin.requireUse(player));
    }

    @Test public void aChangedPriceCannotExecuteAnOldConfirmation() throws Exception {
        Main plugin = mock(Main.class); when(plugin.messages()).thenReturn(messages());
        when(plugin.requireUse(any())).thenReturn(true); when(plugin.requireAccess(any())).thenReturn(true);
        when(plugin.language()).thenReturn("zh-TW"); when(plugin.windowTax()).thenReturn(2);
        Product p = product(); when(plugin.catalogue()).thenReturn(new Catalogue(List.of(p.withPrices(700, 320))));
        Player player = mock(Player.class); when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        ShopWindow ui = new ShopWindow(plugin); AtomicInteger backs = new AtomicInteger();
        var confirm = ShopWindow.class.getDeclaredMethod("confirm", Player.class, Catalogue.Family.class, Product.class, boolean.class, int.class, Runnable.class);
        confirm.setAccessible(true);
        try (var items = mockStatic(Trade.class)) {
            confirm.invoke(ui, player, new Catalogue.Family("stone", "Stone", List.of(p)), p, true, 1, (Runnable) backs::incrementAndGet);
        }
        var form = ArgumentCaptor.forClass(FormWindow.class); verify(player).showFormWindow(form.capture());
        form.getValue().setResponse("true"); ui.onResponse(new PlayerFormRespondedEvent(player, 0, form.getValue()));
        verify(plugin, never()).buy(any(), anyString(), anyInt(), anyBoolean());
        assertEquals(1, backs.get());
    }

    @SuppressWarnings("unchecked")
    @Test public void revokingStallPermissionStopsCreationBeforeStorage() throws Exception {
        Main plugin = mock(Main.class); Stalls service = mock(Stalls.class);
        ShopWindow ui = mock(ShopWindow.class, call -> call.getMethod().getName().equals("text") ? call.getArgument(0) : RETURNS_DEFAULTS.answer(call));
        Player player = mock(Player.class); when(player.hasPermission("tokashop.stall")).thenReturn(true);
        StallWindow windows = new StallWindow(plugin, ui, service);
        var create = StallWindow.class.getDeclaredMethod("create", Player.class); create.setAccessible(true); create.invoke(windows, player);
        var form = ArgumentCaptor.forClass(FormWindow.class); ArgumentCaptor<Consumer<FormResponse>> handler = ArgumentCaptor.forClass(Consumer.class);
        verify(ui).show(eq(player), form.capture(), handler.capture());
        when(player.hasPermission("tokashop.stall")).thenReturn(false);
        ((FormWindowCustom) form.getValue()).setResponse("[null,\"new stall\"]"); handler.getValue().accept(form.getValue().getResponse());
        verify(service, never()).book();
    }
}
