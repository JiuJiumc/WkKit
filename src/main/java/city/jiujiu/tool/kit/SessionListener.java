package city.jiujiu.tool.kit;
import cn.wekyjay.www.wkkit.WkKit;
import cn.wekyjay.www.wkkit.kit.*;
import cn.wekyjay.www.wkkit.edit.*;
import cn.wekyjay.www.wkkit.invholder.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.*;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.*;
public final class SessionListener implements Listener {
    @EventHandler public void join(PlayerJoinEvent e) {
        Player p=e.getPlayer();String name=p.getName();
        try {TaskScheduler.runTaskAsynchronously(() -> {try {WkKit.getWkKit().backend().registerKnown(name);}catch(Exception ignored) {}});}catch(RuntimeException ignored) {}
        TaskScheduler.player(p,() -> WkKit.getWkKit().forPlayer(p,"join",() -> {
            var plugin=WkKit.getWkKit();var cfg=plugin.getKitConfig();var data=WkKit.getPlayerData();
            Kit kit=Kit.getKit(cfg.getString("NewComer.Kit","NCKit"));
            if(cfg.getBoolean("NewComer.Enable") && kit!=null && !data.contain_Kit(name,kit.getKitname()) && (!cfg.getBoolean("NewComer.Strict") || !p.hasPlayedBefore())) {
                if(cfg.getBoolean("NewComer.Auto")) {
                    if(cfg.getInt("NewComer.Mode",1)==2) {
                        if(!cn.wekyjay.www.wkkit.tool.WKTool.hasSpace(p,kit)) {p.sendMessage("§e新手礼包背包空间不足，请空出空间后重新登录。");return;}
                        var getter=new KitGetter();if(kit.getVault()!=null && kit.getVault()>0 && !getter.runVault(kit,p)) return;
                        cn.wekyjay.www.wkkit.tool.WKTool.addItem(p,kit.getItemStacks());getter.runCommands(kit,p);getter.runMythicMobs(kit,p);
                    } else data.setMailNum(name,kit.getKitname(),data.getMailKitNum(name,kit.getKitname())+1);
                    data.setKitToFile(name,kit.getKitname(),"false",0);
                } else data.setKitToFile(name,kit.getKitname(),"true",1);
            }
            if(cfg.getBoolean("Setting.OnlineReminder") && data.contain_Mail(name)) p.sendMessage("§6啾啾礼包 §e邮箱有待领取礼包，输入 §f/kit mail §e查看。");
        }),40);
    }
    @EventHandler public void quit(PlayerQuitEvent e) {EditKit.PAGE_REQUESTS.remove(e.getPlayer().getUniqueId());EditorInput.clear(e.getPlayer().getUniqueId());}
    public static boolean managed(Inventory inv) {if(inv==null) return false;var h=inv.getHolder();return h instanceof MailHolder || h instanceof MenuHolder || h instanceof KitPreviewHolder || h instanceof EditKitHolder || h instanceof EditKitMainHolder || h instanceof EditKitGroupHolder || h instanceof EditKitItemHolder;}
    @EventHandler(priority=EventPriority.HIGHEST) public void drag(InventoryDragEvent e) {
        if(managed(e.getInventory()) || e.getView().getTitle().equals(EditGUI.getEditGUI().getTitile())) {
            if(e.getInventory().getHolder() instanceof EditKitItemHolder && ((Player)e.getWhoClicked()).isOp() && e.getRawSlots().stream().allMatch(i -> i<36)) return;
            e.setCancelled(true);
        }
    }
}
