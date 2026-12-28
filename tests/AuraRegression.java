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
        final List<ShipAPI> ships=new ArrayList<>();final Map<String,Object> data=new HashMap<>();
        final List<EveryFrameCombatPlugin> plugins=new ArrayList<>();int scans;boolean paused,ended;ShipAPI player;
        World(Unit... units){for(Unit u:units)ships.add(u.api);
            CollisionGridAPI grid=proxy(CollisionGridAPI.class,(m,a)->{if(!m.equals("getCheckIterator"))throw new AssertionError(m);scans++;return ships.iterator();});
            Global.setCombatEngine(proxy(CombatEngineAPI.class,(m,a)->switch(m){
                case "getShips"->ships;case "getShipGrid"->grid;case "isEntityInPlay"->ships.contains(a[0]);
                case "getCustomData"->data;case "getPlayerShip"->player;case "isPaused"->paused;case "isCombatOver"->ended;
                case "addPlugin"->{EveryFrameCombatPlugin p=(EveryFrameCombatPlugin)a[0];plugins.add(p);p.init(Global.getCombatEngine());yield null;}
                case "removePlugin"->plugins.remove(a[0]);default->null;}));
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
    static void presenceAndCleanup(){
        Unit a=new Unit("a",0,0),b=new Unit("b",1,300),c=new Unit("c",0,600);World w=new World(a,b,c);
        CombatPresence population=CombatPresence.of("participants",s->s.getOwner()==0||s.getOwner()==1);
        population.register(a.api);population.register(a.api);population.register(b.api);
        eq(2,population.count(),"identity-deduplicated count");
        c.alive=false;population.register(c.api);eq(2,population.count(),"invalid members rejected");
        w.ships.remove(b.api);eq(1,population.count(),"removed member pruned synchronously");
        population.unregister(a.api);eq(0,population.count(),"explicit unregister");check(w.plugins.isEmpty(),"empty presence unregisters plugin");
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
        AuraManager.register(live.api,finalSpec);end.step(.01f);end.ended=true;end.step(0f);
        eq(1,endExit[0],"combat end clears target");eq(1,endRemove[0],"combat end clears source");
    }
    public static void main(String[] args){
        discoveryAndUniqueHandoff();stacking();sharedDiscovery();presenceAndCleanup();callbackRetirement();
        System.out.println("AuraRegression: "+checks+" checks passed");
    }
}
