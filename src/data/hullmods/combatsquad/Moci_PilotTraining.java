package data.hullmods.combatsquad;

import java.util.List;
import com.fs.starfarer.api.impl.campaign.ids.Skills;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.characters.PersonAPI;

/**
 * 机师培养系统 - 负责经验获取、等级提升和技能成长
 * 类似wingcom的机师成长机制
 */
public class Moci_PilotTraining {
    
    // 经验事件类型
    public enum ExperienceEvent {
        ENEMY_KILLED(50f),           // 击杀敌舰
        DAMAGE_DEALT(0.05f),         // 对敌造成伤害（每点伤害）
        SURVIVAL_TIME(0.3f),         // 生存时间（每秒）
        MISSION_COMPLETE(25f),       // 任务完成
        ASSIST_ALLY(8f),             // 协助友军
        OVERLOAD_ENEMY(5f),          // 触发敌舰过载
        ELITE_KILL(200f),             // 击杀精英敌舰
        LOW_HEALTH_SURVIVAL(10f),    // 低血量生存
        FORMATION_BONUS(2f),         // 编队协作奖励
        BATTLE_VICTORY(550f);       // 战斗获胜（用于测试升级功能）
        
        private final float baseExperience;
        
        ExperienceEvent(float baseExperience) {
            this.baseExperience = baseExperience;
        }
        
        public float getBaseExperience() {
            return baseExperience;
        }
    }
    
    // 余额制。表的索引为目标等级，升级只扣本次费用，剩余经验留到下一级。
    private static final int[] LEVEL_COST = {0, 100, 450, 1200, 2700, 5700, 10700, 18700};
    public static final int MAX_LEVEL = LEVEL_COST.length - 1;
    private static final List<String> TRAINABLE = List.of(Skills.COMBAT_ENDURANCE, Skills.HELMSMANSHIP,
            Skills.ENERGY_WEAPON_MASTERY, Skills.BALLISTIC_MASTERY, Skills.FIELD_MODULATION, Skills.TARGET_ANALYSIS,
            Skills.IMPACT_MITIGATION, Skills.DAMAGE_CONTROL, Skills.POLARIZED_ARMOR, Skills.POINT_DEFENSE,
            Skills.MISSILE_SPECIALIZATION, Skills.SYSTEMS_EXPERTISE);

    public static int costForLevel(int targetLevel) {
        return LEVEL_COST[Math.max(0, Math.min(MAX_LEVEL, targetLevel))];
    }

    public static List<String> availableSkills(PersonAPI pilot) {
        // 控制台会打乱可选技能顺序，不能返回共享或不可变的列表。
        List<String> result = new java.util.ArrayList<>();
        for (String id : TRAINABLE) if (!pilot.getStats().hasSkill(id)) result.add(id);
        return result;
    }

    private static final float MAX_EXPERIENCE = 30000f;
    
    /**
     * 为机师添加经验
     */
    public static void addExperience(String commanderId, int pilotIndex, ExperienceEvent event, 
                                   float multiplier, boolean persistent) {
        PersonAPI pilot = Moci_PilotManager.getPilot(commanderId, pilotIndex, persistent);
        if (pilot == null) {
            return;
        }
        
        // 检查是否已达满级，满级军官不再获得经验
        int currentLevel = pilot.getStats().getLevel();
        if (currentLevel >= MAX_LEVEL) {
            return;
        }
        
        float currentExp = Moci_PilotManager.getExperience(commanderId, pilotIndex, persistent);
        
        // 如果已达到满级经验，不再添加经验
        if (currentExp >= MAX_EXPERIENCE) {
            return;
        }
        
        // 简化的经验计算：基础经验 * 倍数
        float expGain = event.getBaseExperience() * multiplier;
        float newExp = Math.min(currentExp + expGain, MAX_EXPERIENCE); // 限制最大经验值
        
        // 保存新经验值
        Moci_PilotManager.saveExperience(commanderId, pilotIndex, newExp, persistent);
        
    }
    
    public static boolean manualLevelUpPilot(String commanderId, int pilotIndex, boolean persistent) {
        return upgrade(commanderId, pilotIndex, persistent, null);
    }

    /** 同时提交等级、选择的技能和扣费。旧的纯升级入口沿用相同的费用和上限。 */
    public static boolean upgrade(String commanderId, int index, boolean persistent, String skillId) {
        PersonAPI pilot = Moci_PilotManager.getPilot(commanderId, index, persistent);
        if (pilot == null) return false;
        var stats = pilot.getStats();
        int level = stats.getLevel();
        if (level < 0 || level >= MAX_LEVEL || (skillId != null && (!TRAINABLE.contains(skillId) || stats.hasSkill(skillId)))) return false;
        float balance = Moci_PilotManager.getExperience(commanderId, index, persistent);
        int cost = costForLevel(level + 1);
        if (!Float.isFinite(balance) || balance < cost) return false;
        try {
            stats.setLevel(level + 1);
            if (skillId != null) stats.setSkillLevel(skillId, 1f);
            if (stats.getLevel() != level + 1 || (skillId != null && stats.getSkillLevel(skillId) != 1f)) {
                throw new IllegalStateException("Pilot upgrade was not applied");
            }
            Moci_PilotManager.saveExperience(commanderId, index, balance - cost, persistent);
            return true;
        } catch (RuntimeException ex) {
            // 游戏或第三方回调可能在实际修改以后才报错，只恢复本次操作改变的字段。
            try {
                if (skillId != null && stats.getSkillLevel(skillId) != 0f) stats.setSkillLevel(skillId, 0f);
            } finally {
                try {
                    if (stats.getLevel() != level) stats.setLevel(level);
                } finally {
                    if (Moci_PilotManager.getExperience(commanderId, index, persistent) != balance)
                        Moci_PilotManager.saveExperience(commanderId, index, balance, persistent);
                }
            }
            if (stats.getLevel() != level || (skillId != null && stats.getSkillLevel(skillId) != 0f))
                throw new IllegalStateException("Pilot upgrade rollback failed", ex);
            Global.getLogger(Moci_PilotTraining.class).warn("[MOCI-SQUAD] 机师升级失败，已撤销本次变更", ex);
            return false;
        }
    }

    /**
     * 获取机师等级加成系数 (最高7级)
     */
    public static float getPilotLevelBonus(PersonAPI pilot) {
        if (pilot == null) return 0f;
        
        int level = pilot.getStats().getLevel();
        switch (level) {
            case 0: return 0f;      // 无加成
            case 1: return 0.05f;   // 5%加成
            case 2: return 0.12f;   // 12%加成
            case 3: return 0.22f;   // 22%加成
            case 4: return 0.35f;   // 35%加成
            case 5: return 0.50f;   // 50%加成
            case 6: return 0.68f;   // 68%加成
            case 7: return 0.90f;   // 90%加成
            default: return 0.90f;  // 最大90%加成
        }
    }
    
    /** 旧扩展传入的是从 1 级开始的总经验。新界面传实际等级与余额。 */
    @Deprecated
    public static String getLevelProgressInfo(float totalExperience) {
        int level = 1;
        while (level < MAX_LEVEL && totalExperience >= costForLevel(level + 1)) {
            totalExperience -= costForLevel(++level);
        }
        return getLevelProgressInfo(level, totalExperience);
    }

    /** 仅凭经验余额无法反推实际等级。 */
    public static String getLevelProgressInfo(int currentLevel, float experience) {
        if (currentLevel >= MAX_LEVEL) {
            return Moci_CombatSquadTextRegistry.format(
                    "pilot_training_level_max",
                    "等级 {level} (满级)",
                    "level", String.valueOf(currentLevel));
        }
        
        float nextLevelExp = costForLevel(currentLevel + 1);
        float progress = Math.min(1f, Math.max(0f, experience / nextLevelExp)) * 100f;
        
        return Moci_CombatSquadTextRegistry.format(
                "pilot_training_level_progress",
                "等级 {level} ({progress}%)",
                "level", String.valueOf(currentLevel),
                "progress", String.format("%.1f", progress));
    }
    
    /**
     * 批量处理编队经验事件
     */
    public static void processSquadExperienceEvent(String commanderId, ExperienceEvent event, 
                                                 float multiplier, boolean persistent) {
        int size = Moci_PilotManager.getCurrentSquadSize(commanderId, persistent);
        for (int i = 0; i < size; i++) addExperience(commanderId, i, event, multiplier, persistent);
    }

    /**
     * 计算机师的精英技能上限
     * 机师等级越高，可用的精英技能越多
     * 7级时有3个精英技能可用
     */
    public static int calculatePilotMaxEliteSkills(PersonAPI pilot) {
        if (pilot == null) return 0;
        
        int level = pilot.getStats().getLevel();
        
        // 基础精英技能数量（来自游戏设置和玩家加成）
        com.fs.starfarer.api.characters.MutableCharacterStatsAPI playerStats = Global.getSector().getPlayerFleet().getFleetData().getCommander().getStats();
        int baseElite = (int)Global.getSettings().getInt("officerMaxEliteSkills") + 
                       (int)playerStats.getDynamic().getMod(com.fs.starfarer.api.impl.campaign.ids.Stats.OFFICER_MAX_ELITE_SKILLS_MOD).computeEffective(0);
        
        // 机师等级加成：更平缓的精英技能获得曲线
        int levelBonus = 0;
        if (level >= 1) levelBonus = 1; // 1级+1个精英技能
        if (level >= 4) levelBonus = 2; // 4级+2个精英技能（总共2个）
        if (level >= 7) levelBonus = 3; // 7级+3个精英技能（总共3个）
        
        int maxElite = baseElite + levelBonus;
        
        return maxElite;
    }
    
    /**
     * 单独的精英化技能方法
     */
    public static boolean elitePilotSkill(String commanderId, int pilotIndex, String skillId, boolean persistent) {
        PersonAPI pilot = Moci_PilotManager.getPilot(commanderId, pilotIndex, persistent);
        if (pilot == null) {
            return false;
        }
        
        // 检查是否已经拥有该技能
        if (!pilot.getStats().hasSkill(skillId)) {
            return false;
        }
        
        // 检查是否已经精英化
        if (pilot.getStats().getSkillLevel(skillId) >= 2) {
            return false;
        }
        
        // 检查精英技能上限
        int maxElite = calculatePilotMaxEliteSkills(pilot);
        int currentEliteSkills = com.fs.starfarer.api.util.Misc.getNumEliteSkills(pilot);
        
        if (currentEliteSkills >= maxElite) {
            return false;
        }
        
        // 精英化技能
        pilot.getStats().setSkillLevel(skillId, 2);
        
        return true;
    }
} 
