package org.moci.mechlib.tests;
import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.combat.*;
import org.moci.mechlib.api.*;
import org.lwjgl.util.vector.Vector2f;
import java.lang.reflect.Proxy;
import java.util.*;
import java.util.function.BiFunction;

public final class AuraRegression {
    static int checks;
    static void check(boolean ok,String label){checks++;if(!ok)throw new AssertionError(label);}
    static void eq(Object expected,Object actual,String label){check(Objects.equals(expected,actual),label+" expected "+expected+" got "+actual);}
    static <T>T proxy(Class<T> type,BiFunction<String,Object[],Object> fn){
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(),new Class<?>[]{type},(o,m,a)->{
            // Give ships with matching IDs value equality to expose accidental use of equals for membership.
            if (o instanceof ShipAPI ship) {
                if (m.getName().equals("hashCode")) return ship.getId().hashCode();
                if (m.getName().equals("equals")) return a[0] instanceof ShipAPI other && ship.getId().equals(other.getId());
            }
            if(m.getName().equals("hashCode"))return System.identityHashCode(o);
            if(m.getName().equals("equals"))return o==a[0];
            Object r=fn.apply(m.getName(),a==null?new Object[0]:a);
            if(r!=null)return r;
            if(m.getReturnType()==boolean.class)return false;
            if(m.getReturnType()==int.class)return 0;
            if(m.getReturnType()==float.class)return 0f;
            return null;
        }));
    }
    static final class Unit {
        final Vector2f pos=new Vector2f();final ShipAPI api;boolean alive=true;int owner;
        Unit(String id,int side,float x){owner=side;pos.x=x;
            api=proxy(ShipAPI.class,(m,a)->switch(m){
                case "getId"->id;case "getOwner"->owner;case "getLocation"->pos;case "getCollisionRadius"->20f;
                case "isAlive"->alive;case "isHulk"->!alive;case "wasRemoved"->!alive;default->null;});
        }
    }
    static final class World {
        final CombatEngineAPI engine;
        final List<ShipAPI> ships=new ArrayList<>();final Map<String,Object> data=new HashMap<>();
        final List<EveryFrameCombatPlugin> plugins=new ArrayList<>();int scans,fullScans;boolean paused,ended;ShipAPI player;
        World(Unit... units){for(Unit u:units)ships.add(u.api);
            CollisionGridAPI grid=proxy(CollisionGridAPI.class,(m,a)->{if(!m.equals("getCheckIterator"))throw new AssertionError(m);scans++;return ships.iterator();});
            engine=proxy(CombatEngineAPI.class,(m,a)->switch(m){
                case "getShips"->{fullScans++;yield ships;}case "getShipGrid"->grid;
                case "isEntityInPlay"->ships.stream().anyMatch(ship->ship==a[0]);
                case "getCustomData"->data;case "getPlayerShip"->player;case "isPaused"->paused;case "isCombatOver"->ended;
                case "addPlugin"->{EveryFrameCombatPlugin p=(EveryFrameCombatPlugin)a[0];plugins.add(p);p.init(Global.getCombatEngine());yield null;}
                case "removePlugin"->plugins.remove(a[0]);default->null;});
            Global.setCombatEngine(engine);
        }
        void step(float dt){for(EveryFrameCombatPlugin p:List.copyOf(plugins))p.advance(dt,List.of());}
    }
    static void discoveryAndUniqueHandoff(){
        Unit a=new Unit("a",0,0),b=new Unit("b",0,0),wing=new Unit("wing",0,90),
            edge=new Unit("edge",0,100),enemy=new Unit("enemy",1,20),dead=new Unit("dead",0,20);dead.alive=false;
        World w=new World(a,b,wing,edge,enemy,dead);int[] applied={0},entered={0},exited={0},count={0};
        AuraSpec spec=AuraSpec.builder("unique").range(100).refreshInterval(0).candidates((s,t)->t==wing.api||t==edge.api)
            .onEnter(s->entered[0]++).onApply((t,s,v)->{if(t==wing.api){eq(1f,v,"unique strength");applied[0]++;}})
            .onExit(s->{if(s==wing.api)exited[0]++;}).onSourceFrame((s,n)->{if(s==a.api)count[0]=n;}).build();
        AuraManager.register(a.api,spec);AuraManager.register(b.api,spec);w.step(.01f);
        eq(2,w.scans,"one query per refreshing source");eq(1,applied[0],"overlap applies once");
        eq(1,entered[0],"one entry");eq(1,count[0],"own source and exact boundary excluded");check(AuraManager.isCovered(wing.api,spec),"covered");
        b.pos.x=1500;w.step(.01f);eq(0,exited[0],"overlap holds target");
        a.pos.x=-1500;w.step(.01f);eq(1,exited[0],"exit after last source");check(!AuraManager.isCovered(wing.api,spec),"uncovered");
        w.paused=true;int scans=w.scans;wing.pos.x=0;w.step(1f);eq(scans,w.scans,"paused manager does no work");
    }
    static void stacking(){
        for(AuraSpec.Stacking mode:List.of(AuraSpec.Stacking.ADDITIVE,AuraSpec.Stacking.CAPPED,AuraSpec.Stacking.STRONGEST,AuraSpec.Stacking.NEAREST)){
            Unit a=new Unit("a",0,0),b=new Unit("b",0,50),target=new Unit("t",0,10);World w=new World(a,b,target);
            float[] value={-1};ShipAPI[] winner={target.api};
            AuraSpec.Builder builder=AuraSpec.builder(mode.name()).range(200).refreshInterval(0)
                .strength(s->s==a.api?.6f:.4f).stacking(mode)
                .onApply((t,s,v)->{if(t==target.api){value[0]=v;winner[0]=s;}});
            if(mode==AuraSpec.Stacking.CAPPED)builder.cap(.8f);
            AuraSpec spec=builder.build();AuraManager.register(a.api,spec);AuraManager.register(b.api,spec);w.step(.01f);
            switch(mode){
                case ADDITIVE->{eq(1f,value[0],"additive");eq(null,winner[0],"additive source");}
                case CAPPED->{eq(.8f,value[0],"capped");eq(null,winner[0],"capped source");}
                case STRONGEST->{eq(.6f,value[0],"strongest");eq(a.api,winner[0],"strongest source");}
                case NEAREST->{eq(.6f,value[0],"nearest");eq(a.api,winner[0],"nearest source");}
                default->throw new AssertionError(mode);
            }
        }
    }
    static void sharedDiscovery(){
        List<Unit> units=new ArrayList<>();for(int i=0;i<24;i++)units.add(new Unit("ship-"+i,0,40*i));
        World w=new World(units.toArray(Unit[]::new));
        List<AuraSpec> specs=new ArrayList<>();
        for(int effect=0;effect<3;effect++)specs.add(AuraSpec.builder("shared-"+effect)
            .range(1500).refreshInterval(.25f).build());
        for(int source=0;source<8;source++)for(AuraSpec spec:specs)AuraManager.register(units.get(source).api,spec);
        int before=w.scans;for(int i=0;i<600;i++)w.step(1f/60f);
        int queries=w.scans-before;System.out.println("sharedAura gridQueries="+queries+" separatePassBaseline=960");
        check(queries<=8*41,"three aura definitions share each ready source query");
    }
    static void presenceSnapshots() {
        Unit a = new Unit("rx0", 0, 0), b = new Unit("rx0", 1, 300), c = new Unit("c", 0, 600);
        World w = new World(a, b, c);
        AuraManager.Presence group = AuraManager.presence("participants", s -> s.getOwner() < 2);
        check(AuraManager.members(group).isEmpty() && w.plugins.isEmpty(), "reads do not create a manager");
        AuraManager.register(a.api, group);
        AuraManager.register(b.api, group);
        List<ShipAPI> first = AuraManager.members(group);
        check(first.size() == 2 && first.get(0) == a.api && first.get(1) == b.api,
                "equal but distinct ships register in order across sides");
        AuraManager.register(a.api, group);
        w.step(.01f);
        check(first == AuraManager.members(w.engine, group), "repeat registration and tick reuse the same snapshot");
        try {
            first.set(0, c.api);
            throw new AssertionError("snapshot accepted a write");
        } catch (UnsupportedOperationException expected) {
            check(first.get(0) == a.api, "snapshot is immutable");
        }

        AuraManager.unregister(b.api, group);
        AuraManager.register(c.api, group);
        List<ShipAPI> next = AuraManager.members(group);
        check(next != first && next.size() == 2 && next.get(0) == a.api && next.get(1) == c.api,
                "same-size replacement removes only the requested identity and updates the snapshot");
        check(first.get(1) == b.api, "prior snapshot remains intact");
        c.alive = false;
        eq(List.of(a.api), AuraManager.members(group), "dead member pruned before the next tick");
        AuraManager.register(c.api, group);
        eq(1, AuraManager.members(group).size(), "dead member cannot rejoin");
        w.ships.removeIf(ship -> ship == a.api);
        check(AuraManager.members(w.engine, group).isEmpty(), "removed member pruned synchronously");
        w.step(.01f);
        check(w.plugins.isEmpty(), "empty presence retires its plugin");
        eq(0, w.scans + w.fullScans, "presence never enumerates the battle or grid");
    }

    static void admissionAndValidity() {
        Unit unit = new Unit("candidate", 0, 0);
        World w = new World(unit);
        boolean[] admitted = {false};
        int[] admissions = {0};
        AuraManager.Presence group = AuraManager.presence("conditional",
                s -> { admissions[0]++; return admitted[0]; }, s -> s.getOwner() == 0);
        AuraManager.register(unit.api, group);
        check(AuraManager.members(group).isEmpty() && w.plugins.isEmpty(), "rejected admission creates no plugin");
        admitted[0] = true;
        unit.owner = 1;
        AuraManager.register(unit.api, group);
        unit.owner = 0;
        check(AuraManager.members(group).isEmpty(), "dynamic validity checked at registration");
        AuraManager.register(unit.api, group);
        int calls = admissions[0];
        admitted[0] = false;
        AuraManager.register(unit.api, group);
        w.step(.01f);
        eq(List.of(unit.api), AuraManager.members(group), "admission is not a continuing validity condition");
        eq(calls, admissions[0], "duplicate registration, ticks and reads skip admission");
        unit.owner = 1;
        check(AuraManager.members(group).isEmpty(), "dynamic change invalidates membership synchronously");
        unit.owner = 0;
        check(AuraManager.members(group).isEmpty(), "removed ships need explicit registration to rejoin");
    }

    static void nestedMembershipRead() {
        Unit a = new Unit("a", 0, 0), b = new Unit("b", 0, 1);
        World w = new World(a, b);
        AuraManager.Presence second = AuraManager.presence("b", ship -> true);
        boolean[] inspect = {false};
        AuraManager.Presence first = AuraManager.presence("a", ship ->
                !inspect[0] || AuraManager.members(second).isEmpty());
        AuraManager.register(a.api, first);
        AuraManager.register(b.api, second);
        inspect[0] = true;
        b.alive = false;
        w.step(.01f);
        eq(List.of(a.api), AuraManager.members(first), "nested read prunes the other group");
        AuraManager.unregister(a.api, first);
        check(w.plugins.isEmpty(), "nested membership read leaves no stale groups");
    }

    static void mixedLifecycle() {
        Unit source = new Unit("source", 0, 0), wing = new Unit("wing", 0, 25);
        World w = new World(source, wing);
        AuraManager.Presence group = AuraManager.presence("roster", s -> true);
        AuraManager.register(source.api, group);
        EveryFrameCombatPlugin manager = w.plugins.get(0);
        AuraSpec[] ref = new AuraSpec[1];
        ref[0] = AuraSpec.builder("mixed").range(100)
                .candidates((s, t) -> {
                    List<ShipAPI> hits = new ArrayList<>();
                    AuraManager.forEachNearby(s, 100, AuraFilter.ALL, hits::add);
                    eq(List.of(t), hits, "synchronous query inside a discovery pass sees the same target");
                    return true;
                })
                .onApply((t, s, v) -> {
                    AuraManager.unregister(s, group);
                    AuraManager.register(t, group);
                    eq(List.of(t), AuraManager.members(group), "presence changes take effect inside the callback");
                    AuraManager.unregister(s, ref[0]);
                }).build();
        AuraManager.register(source.api, ref[0]);
        w.step(.01f);
        eq(List.of(manager), w.plugins, "presence, aura and synchronous query share one manager");
        check(AuraManager.isCovered(wing.api, ref[0]), "aura removal still waits for the next tick");
        w.step(.01f);
        check(!AuraManager.isCovered(wing.api, ref[0]), "deferred aura removal reconciled");
        eq(List.of(manager), w.plugins, "presence keeps the original manager alive");
        AuraManager.unregister(wing.api, group);
        check(w.plugins.isEmpty() && AuraManager.members(group).isEmpty(), "last registration releases the manager");
    }

    static void separateBattles() {
        Unit a = new Unit("a", 0, 0), b = new Unit("b", 0, 0);
        AuraManager.Presence group = AuraManager.presence("shared-definition", s -> true);
        World first = new World(a);
        AuraManager.register(a.api, group);
        World second = new World(b);
        check(AuraManager.members(group).isEmpty(), "a new combat starts empty");
        AuraManager.register(b.api, group);
        eq(List.of(a.api), AuraManager.members(first.engine, group), "explicit engine resolves its own roster");
        eq(List.of(b.api), AuraManager.members(group), "implicit engine resolves current roster");
        second.ended = true;
        second.step(0f);
        check(second.plugins.isEmpty() && AuraManager.members(group).isEmpty(), "combat end clears living members");
        AuraManager.register(b.api, group);
        check(second.plugins.isEmpty(), "ended combat rejects registrations");
        eq(List.of(a.api), AuraManager.members(first.engine, group), "ending a different combat preserves its roster");
        Global.setCombatEngine(first.engine);
        AuraManager.unregister(a.api, group);
        check(first.plugins.isEmpty(), "explicit removal releases a presence-only manager");
    }

    static void interruptedDiscovery() {
        Unit source = new Unit("source", 0, 0), target = new Unit("target", 0, 10);
        World w = new World(source, target);
        RuntimeException failure = new RuntimeException("candidate predicate failed");
        boolean[] fail = {true};
        AuraSpec spec = AuraSpec.builder("interrupted").range(100)
                .candidates((s, t) -> { if (fail[0]) throw failure; return true; }).build();
        AuraManager.register(source.api, spec);
        try {
            w.step(.01f);
            throw new AssertionError("predicate failure was lost");
        } catch (RuntimeException actual) {
            check(actual == failure, "aura candidate failure propagates");
        }
        fail[0] = false;
        w.step(.01f);
        check(AuraManager.isCovered(target.api, spec), "failed discovery leaves no stale identities");
    }
    static void callbackRetirement(){
        Unit a=new Unit("a",0,0),target=new Unit("t",0,10);World w=new World(a,target);
        int[] entered={0},exited={0},removed={0};AuraSpec[] ref=new AuraSpec[1];
        AuraSpec spec=AuraSpec.builder("cleanup").range(100).refreshInterval(0)
            .onEnter(s->entered[0]++).onExit(s->exited[0]++)
            .onApply((t,s,v)->AuraManager.unregister(a.api,ref[0]))
            .onRemove(s->removed[0]++).build();ref[0]=spec;AuraManager.register(a.api,spec);
        w.step(.01f);eq(1,entered[0],"callback entry");check(w.plugins.size()==1,"callback unregister deferred");
        w.step(.01f);eq(1,exited[0],"queued unregister exit");eq(1,removed[0],"source removal callback");
        check(w.plugins.isEmpty(),"empty plugin removed");
        Unit live=new Unit("source",0,0),victim=new Unit("victim",0,10);World end=new World(live,victim);
        int[] endExit={0},endRemove={0};
        AuraSpec finalSpec=AuraSpec.builder("end").range(100).onExit(s->endExit[0]++).onRemove(s->endRemove[0]++).build();
        AuraManager.Presence group = AuraManager.presence("survivors", s -> true);
        AuraManager.register(live.api,finalSpec);
        AuraManager.register(victim.api,group);
        eq(1,end.plugins.size(),"aura-first registration shares the plugin");
        end.step(.01f);end.ended=true;end.step(0f);
        eq(1,endExit[0],"combat end clears target");eq(1,endRemove[0],"combat end clears source");
        check(end.plugins.isEmpty() && AuraManager.members(group).isEmpty(),"mixed manager retires at combat end");
    }
    public static void main(String[] args){
        discoveryAndUniqueHandoff();stacking();sharedDiscovery();presenceSnapshots();admissionAndValidity();
        nestedMembershipRead();mixedLifecycle();separateBattles();interruptedDiscovery();callbackRetirement();
        System.out.println("AuraRegression: "+checks+" checks passed");
    }
}
