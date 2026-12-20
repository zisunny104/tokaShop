package dev.toka.shop;
import cn.nukkit.Player;
import cn.nukkit.command.CommandSender;
import dev.toka.i18n.Messages;
import org.junit.Test;
import java.nio.file.Files;
import static org.mockito.Mockito.*;
public class RootEntryTest {
 @Test public void playerMenuAndAdministrationHaveSeparatePermissions() throws Exception {
  Main plugin=mock(Main.class,CALLS_REAL_METHODS);
  set(plugin,"messages",new Messages(getClass().getClassLoader(),Files.createTempDirectory("shop-entry"),"zh-TW",ignored->{}));
  var shop=mock(ShopWindow.class);var admin=mock(AdminWindow.class);set(plugin,"window",shop);set(plugin,"admin",admin);
  Player player=mock(Player.class);when(player.hasPermission("tokashop.use")).thenReturn(true);
  plugin.onCommand(player,null,"shop",new String[0]);verifyNoInteractions(shop,admin);
  plugin.onCommand(player,null,"shop",new String[]{"menu"});verify(shop).open(player);
  plugin.onCommand(player,null,"shop",new String[]{"admin"});verifyNoInteractions(admin);
  when(player.hasPermission("tokashop.admin")).thenReturn(true);
  plugin.onCommand(player,null,"shop",new String[]{"admin"});verify(admin).open(player);
  CommandSender console=mock(CommandSender.class);plugin.onCommand(console,null,"shop",new String[]{"admin"});
  verify(console).sendMessage(contains("遊戲內"));verify(admin,times(1)).open(any());
 }
 private void set(Main plugin,String name,Object value)throws Exception{var field=Main.class.getDeclaredField(name);field.setAccessible(true);field.set(plugin,value);}
}