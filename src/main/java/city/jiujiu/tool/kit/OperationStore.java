package city.jiujiu.tool.kit;

import cn.wekyjay.www.wkkit.WkKit;
import cn.wekyjay.www.wkkit.mysql.MySQLManager;
import cn.wekyjay.www.wkkit.tool.Druid;
import java.sql.*;
import java.util.*;

/** Durable operation envelope: crash/unknown delivery is held for review, never replayed. */
public final class OperationStore {
    public record Prepared(String receipt,PlayerSnapshot.State state) {}
    private final String prefix;
    @FunctionalInterface public interface Connections {Connection open() throws SQLException;}
    private final Connections connections;
    public OperationStore(String prefix) {this(prefix,() -> {if(!MySQLManager.get().isReady()) throw new SQLException("礼包数据库未就绪");return Druid.getConnection();});}
    public OperationStore(String prefix,Connections connections) {
        this.connections=connections;
        if(!prefix.matches("[a-zA-Z0-9_]{0,40}")) throw new IllegalArgumentException("非法数据库表前缀");
        this.prefix=prefix;
    }
    public String prefix() { return prefix; }
    public Connection connection() throws SQLException {return connections.open();}
    public void initialize() throws SQLException {
        try(Connection c=connection(); Statement s=c.createStatement()) {
            s.executeUpdate("CREATE TABLE IF NOT EXISTS "+prefix+"tool_operations (player VARCHAR(50) PRIMARY KEY, receipt VARCHAR(36) NOT NULL, status VARCHAR(20) NOT NULL, started BIGINT NOT NULL, operation VARCHAR(120) NOT NULL)");
            s.executeUpdate("CREATE TABLE IF NOT EXISTS "+prefix+"tool_known_players (name VARCHAR(50) PRIMARY KEY)");
            if(c.getMetaData().getDatabaseProductName().toLowerCase(java.util.Locale.ROOT).contains("sqlite")) s.executeUpdate("CREATE INDEX IF NOT EXISTS "+prefix+"known_nocase ON "+prefix+"tool_known_players(name COLLATE NOCASE)");
        }
    }
    public Prepared prepare(String player,String operation) throws SQLException {
        String receipt=UUID.randomUUID().toString();
        try(Connection c=connection()) {
            c.setAutoCommit(false);
            try {
                try(PreparedStatement p=c.prepareStatement("INSERT INTO "+prefix+"tool_operations (player,receipt,status,started,operation) VALUES (?,?,'prepared',?,?)")) {
                    p.setString(1,player); p.setString(2,receipt); p.setLong(3,System.currentTimeMillis()); p.setString(4,operation.substring(0,Math.min(120,operation.length()))); p.executeUpdate();
                }
                var state=read(c,player);
                c.commit(); return new Prepared(receipt,state);
            } catch(Exception e) { c.rollback(); throw e; }
        }
    }
    public PlayerSnapshot.State read(String player) throws SQLException { try(Connection c=connection()) { return read(c,player); } }
    private PlayerSnapshot.State read(Connection c,String player) throws SQLException {
        var state=new PlayerSnapshot.State(player);
                    try(PreparedStatement p=c.prepareStatement("SELECT kitname,data,time FROM "+prefix+"player WHERE player=?")) {
                        p.setString(1,player); p.setMaxRows(4097);
                        try(ResultSet r=p.executeQuery()) { while(r.next()) { if(state.claims.size()>=4096) throw new SQLException("玩家礼包记录超过4096条，拒绝加载"); state.claims.put(r.getString(1),new PlayerSnapshot.Claim(r.getString(2),r.getInt(3))); } }
                    }
                    try(PreparedStatement p=c.prepareStatement("SELECT kitname,num FROM "+prefix+"maildata WHERE player=?")) {
                        p.setString(1,player); p.setMaxRows(4097);
                        try(ResultSet r=p.executeQuery()) { while(r.next()) { if(state.mail.size()>=4096) throw new SQLException("玩家邮箱种类超过4096条，拒绝加载"); state.mail.put(r.getString(1),r.getInt(2)); } }
                    }
        state.originalMail.putAll(state.mail);return state;
    }
    public void finish(Prepared op,PlayerSnapshot.Changes changes,boolean success) throws Exception {
        if(!op.state().player.equals(changes.player())) throw new SQLException("凭据与玩家不一致");
        try(Connection c=connection()) {
            c.setAutoCommit(false);
            try {
                int claimed=update(c,"UPDATE "+prefix+"tool_operations SET status='finishing' WHERE player=? AND receipt=? AND status='prepared'",changes.player(),op.receipt());
                if(claimed!=1) { c.rollback(); return; }
                {
                    for(var entry:changes.claims().entrySet()) {
                        String k=entry.getKey(); var value=entry.getValue();
                        if(value==null) { update(c,"DELETE FROM "+prefix+"player WHERE player=? AND kitname=?",changes.player(),k); continue; }
                        int n=update(c,"UPDATE "+prefix+"player SET data=?,time=? WHERE player=? AND kitname=?",value.data(),value.times(),changes.player(),k);
                        if(n==0) update(c,"INSERT INTO "+prefix+"player (player,kitname,data,time) VALUES (?,?,?,?)",changes.player(),k,value.data(),value.times());
                    }
                    for(var entry:changes.mail().entrySet()) {
                        String k=entry.getKey(); int value=entry.getValue();
                        if(value==0) continue;
                        if(value>60000 || value< -60000) throw new SQLException("邮箱增量超出范围");
                        int n=update(c,"UPDATE "+prefix+"maildata SET num=num+? WHERE player=? AND kitname=? AND num+?>=0 AND num+?<=60000",value,changes.player(),k,value,value);
                        if(n==0) {
                            if(value<0) throw new SQLException("邮箱余量不足，保留未决凭据");
                            update(c,"INSERT INTO "+prefix+"maildata (player,kitname,num) VALUES (?,?,?)",changes.player(),k,value);
                        }
                        update(c,"DELETE FROM "+prefix+"maildata WHERE player=? AND kitname=? AND num=0",changes.player(),k);
                    }
                }
                if(success) update(c,"DELETE FROM "+prefix+"tool_operations WHERE player=? AND receipt=?",changes.player(),op.receipt());
                else update(c,"UPDATE "+prefix+"tool_operations SET status='review' WHERE player=? AND receipt=?",changes.player(),op.receipt());
                c.commit();
            } catch(Exception e) { c.rollback(); throw e; }
        }
    }
    private static int update(Connection c,String sql,Object...args) throws SQLException {
        try(PreparedStatement p=c.prepareStatement(sql)) { for(int i=0;i<args.length;i++) p.setObject(i+1,args[i]); return p.executeUpdate(); }
    }
    public boolean resolve(String player,String receipt) throws SQLException {
        try(Connection c=connection()) {return update(c,"DELETE FROM "+prefix+"tool_operations WHERE player=? AND receipt=?",player,receipt)==1;}
    }
    public List<String> pending() throws SQLException {
        List<String> result=new ArrayList<>();
        try(Connection c=connection(); Statement s=c.createStatement()) {
            s.setMaxRows(100);
            try(ResultSet r=s.executeQuery("SELECT player,receipt,status,operation FROM "+prefix+"tool_operations ORDER BY started")) { while(r.next()) result.add(r.getString(1)+" | "+r.getString(2)+" | "+r.getString(3)+" | "+r.getString(4)); }
        }
        return result;
    }
}
