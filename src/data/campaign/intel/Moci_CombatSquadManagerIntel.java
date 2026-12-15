package data.campaign.intel;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.CampaignFleetAPI;
import com.fs.starfarer.api.campaign.FactionAPI;
import com.fs.starfarer.api.campaign.comm.IntelInfoPlugin;
import com.fs.starfarer.api.campaign.comm.IntelManagerAPI;
import com.fs.starfarer.api.characters.FullName.Gender;
import com.fs.starfarer.api.characters.PersonAPI;
import com.fs.starfarer.api.fleet.FleetMemberAPI;
import com.fs.starfarer.api.fleet.FleetMemberType;
import com.fs.starfarer.api.impl.campaign.intel.BaseIntelPlugin;
import com.fs.starfarer.api.ui.Alignment;
import com.fs.starfarer.api.ui.ButtonAPI;
import com.fs.starfarer.api.ui.CustomPanelAPI;
import com.fs.starfarer.api.ui.IntelUIAPI;
import com.fs.starfarer.api.ui.SectorMapAPI;
import com.fs.starfarer.api.ui.TextFieldAPI;
import com.fs.starfarer.api.ui.TooltipMakerAPI;
import com.fs.starfarer.api.util.Misc;

import data.campaign.fighter.Moci_FighterLoadoutService;
import data.campaign.fighter.ui.Moci_AirSquadronDialog;
import data.hullmods.combatsquad.Moci_CombatSquadOfficierManager;
import data.hullmods.combatsquad.Moci_CombatSquadPilotConfig;
import data.hullmods.combatsquad.Moci_CombatSquadTextRegistry;
import data.hullmods.combatsquad.Moci_CustomWingmanManager;
import data.hullmods.combatsquad.Moci_PilotManager;
import data.hullmods.combatsquad.Moci_PilotTraining;
import data.scripts.util.Moci_TextLoader;

import org.moci.mechlib.api.ManagementPageProvider;
import org.moci.mechlib.core.ContentRegistry;

import java.awt.Color;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** 航空中队、作战小队以及可选扩展页面共用的唯一情报入口。 */
public class Moci_CombatSquadManagerIntel extends BaseIntelPlugin {
    private static final Map<String, ManagementPageProvider> PAGES = new LinkedHashMap<>();

    /** 在提供方的 onApplicationLoad 注册。同一 ID 只保留最后一个提供方。 */
    public static void registerPage(ManagementPageProvider provider) {
        String id = Objects.requireNonNull(provider).id();
        if (id == null || id.isBlank()) throw new IllegalArgumentException("Missing management page id");
        PAGES.put(id, provider);
    }

    /** 战役加载时调用。管理界面不需要每帧脚本或额外的监听器。 */
    public static Moci_CombatSquadManagerIntel ensureRegistered() {
        IntelManagerAPI manager = Global.getSector().getIntelManager();
        Moci_CombatSquadManagerIntel current = null;
        for (IntelInfoPlugin item : new ArrayList<>(manager.getIntel(Moci_CombatSquadManagerIntel.class))) {
            if (!(item instanceof Moci_CombatSquadManagerIntel intel)) continue;
            if (current == null) {
                current = intel;
            } else if (current != intel) {
                manager.removeIntel(intel);
                Global.getSector().removeScript(intel);
            }
        }
        if (current == null) {
            current = new Moci_CombatSquadManagerIntel();
            manager.addIntel(current, true);
        }
        current.setImportant(true);
        return current;
    }

    // 页面、选择器和编辑对象只属于当前 UI，不写入存档，也不跨战役共享。
    protected transient Tab currentTab;
    private transient ManagementPageProvider activeProvider;
    private transient ManagementPageProvider.Page activePage;

    // UI常量
    public static int TAB_BUTTON_HEIGHT = 20;
    public static int TAB_BUTTON_WIDTH = 180;
    public static int ENTRY_HEIGHT = 80;
    public static int IMAGE_WIDTH = 80;
    public static int IMAGE_DESC_GAP = 12;
    public static int SHIP_COMMANDER_GAP = 16;
    public static int COMMANDER_INFO_MAX_WIDTH = 300;

    protected transient Integer selectingPortraitIdx = null;
    protected transient Integer selectingSkillIdx = null;
    protected transient String selectingCommanderId = null;
    protected transient boolean eliteOnlyMode = false; // 是否为纯精英化模式

    // 自定义舰船选择相关状态
    protected transient Integer selectingShipIdx = null; // 正在为哪个机师选择舰船
    protected transient String selectingShipCommanderId = null; // 选择舰船的指挥官ID
    protected transient String selectedSquadShipId = null; // 当前查看小队详情的舰船ID

    /**
     * 构造函数
     */
    public Moci_CombatSquadManagerIntel(PersonAPI member) {
        FleetMemberAPI ship = findShipByOfficer(member);
        this.selectedSquadShipId = ship != null ? ship.getId() : null;
        this.currentTab = Tab.SQUAD;
        logUnformedSquadDiagnostics(ship, "open_by_officer");
    }

    /** 升到目标等级的本次费用。保留控制台及旧调用方使用的入口。 */
    public static float getExperienceForLevel(int level) {
        return Moci_PilotTraining.costForLevel(level);
    }

    /** 构造本身不注册。创建战役入口请使用 ensureRegistered()。 */
    public Moci_CombatSquadManagerIntel() {}

    /**
     * 获取玩家舰队中的所有舰船
     *
     * @return 玩家舰队的所有舰船列表
     */
    public List<FleetMemberAPI> getAllShips() {
        return Global.getSector().getPlayerFleet().getFleetData().getMembersListCopy();
    }

    @Override
    public String getSmallDescriptionTitle() {
        return getName();
    }

    protected String getName() {
        return hasSquadPage() || !PAGES.isEmpty()
                ? csText("management_name", "编队与中队管理") : airTitle();
    }

    @Override
    public boolean hasSmallDescription() {
        return false;
    }

    @Override
    public boolean hasLargeDescription() {
        return true;
    }

    @Override
    public boolean isPlayerVisible() {
        return true;
    }

    /**
     * 为面板创建人物头像元素
     *
     * @param panel  父面板
     * @param person 人物对象
     * @param width  头像宽度
     * @param height 头像高度
     * @return 包含头像的TooltipMakerAPI元素
     */
    public TooltipMakerAPI createPersonImageForPanel(CustomPanelAPI panel,
            PersonAPI person, float width, float height) {
        TooltipMakerAPI image = panel.createUIElement(width, height, false);
        image.addImage(person.getPortraitSprite(), height, 0);
        return image;
    }

    /**
     * 创建舰船图像 -
     */
    public TooltipMakerAPI createFleetMemberImageForPanel(CustomPanelAPI panel,
            FleetMemberAPI member, float width, float height) {
        TooltipMakerAPI image = panel.createUIElement(width, height, false);
        // ：使用单舰列表显示
        List<FleetMemberAPI> singleShip = new ArrayList<FleetMemberAPI>();
        singleShip.add(member);
        image.addShipList(1, 1, height, Misc.getButtonTextColor(), singleShip, 0f);
        return image;
    }

    /**
     * 生成图像 -
     */
    protected TooltipMakerAPI generateImage(CustomPanelAPI panel, FleetMemberAPI member, PersonAPI person) {
        if (member == null && person == null) {
            return null;
        }
        if (member != null) {
            return createFleetMemberImageForPanel(panel, member, IMAGE_WIDTH, ENTRY_HEIGHT);
        } else {
            return createPersonImageForPanel(panel, person, IMAGE_WIDTH, ENTRY_HEIGHT);
        }
    }

    /**
     * 创建编队列表视图 -
     */
    protected void createFleetView(CustomPanelAPI panel, TooltipMakerAPI info, float width) {
        float pad = 3;
        float opad = 10;
        Color h = Misc.getHighlightColor();
        CampaignFleetAPI player = Global.getSector().getPlayerFleet();
        if (player == null)
            return;

        List<FleetMemberAPI> trackedShips = getTrackedShips(player);
        if (trackedShips.isEmpty()) {
            info.addPara(csText("fleet_no_manageable", "当前没有可管理舰船。"), Misc.getGrayColor(), 8f);
            info.addPara(csText("fleet_squad_hint", "安装了作战小队船插的舰船会出现在这里。"), Misc.getGrayColor(), pad);
            selectedSquadShipId = null;
            return;
        }

        float heightPerItem = ENTRY_HEIGHT + opad;
        float itemPanelHeight = Math.max(heightPerItem * trackedShips.size() + opad, ENTRY_HEIGHT + opad * 2f);
        CustomPanelAPI itemPanel = panel.createCustomPanel(width - 8f, itemPanelHeight, null);
        float yPos = opad;

        for (FleetMemberAPI ship : trackedShips) {
            PersonAPI captain = ship.getCaptain();
            PersonAPI captainForPortrait = captain != null ? captain : player.getFleetData().getCommander();
            if (captainForPortrait == null) {
                captainForPortrait = Global.getSector().getPlayerPerson();
            }
            boolean hasEstablishedSquad = hasCombatSquadSystem(ship)
                    && captain != null
                    && !captain.isDefault()
                    && hasEstablishedSquad(captain);

            float shipX = 4f;
            float officerX = shipX + IMAGE_WIDTH + SHIP_COMMANDER_GAP;

            // 舰船图像（纯显示，避免按钮覆盖导致颜色变化）
            TooltipMakerAPI image = generateImage(itemPanel, ship, null);
            itemPanel.addUIElement(image).inTL(shipX, yPos);

            // 军官头像 - 在舰船图像右侧（点击进入编队管理）
            TooltipMakerAPI officerClickHolder = itemPanel.createUIElement(IMAGE_WIDTH, ENTRY_HEIGHT, false);
            List<Object> officerParams = new ArrayList<Object>();
            officerParams.add("open_squad");
            officerParams.add(ship.getId());
            officerClickHolder.addAreaCheckbox("",
                    officerParams,
                    Misc.getBasePlayerColor(),
                    Misc.getDarkPlayerColor(),
                    Misc.getBrightPlayerColor(),
                    IMAGE_WIDTH,
                    ENTRY_HEIGHT,
                    0f);
            itemPanel.addUIElement(officerClickHolder).inTL(officerX, yPos);

            TooltipMakerAPI officerImage = createPersonImageForPanel(itemPanel, captainForPortrait, IMAGE_WIDTH, ENTRY_HEIGHT);
            itemPanel.addUIElement(officerImage).inTL(officerX, yPos);

            float infoX = officerX + IMAGE_WIDTH + IMAGE_DESC_GAP;
            float infoWidth = Math.min(COMMANDER_INFO_MAX_WIDTH, Math.max(100f, width - infoX - 20f));

            // 不用滚动容器：名字较长换行时让这一行自动变高，而不是在 80px 的小框里出现滚动条
            TooltipMakerAPI entry = itemPanel.createUIElement(infoWidth, ENTRY_HEIGHT, false);
            String commanderName = (captain != null && !captain.isDefault()) ? captain.getName().getFullName()
                    : csText("fleet_commander_unassigned", "未分配军官");
            String commanderRank = (captain != null && !captain.isDefault()) ? captain.getRank() : csText("fleet_none", "无");
            String safeCommanderName = escapeTooltipFormat(commanderName);
            String safeCommanderRank = escapeTooltipFormat(commanderRank);
            entry.addPara(csFormat("fleet_label_commander", "指挥官: {value}", "value", safeCommanderName), opad, h, safeCommanderName);
            entry.addPara(csFormat("fleet_label_rank", "军衔: {value}", "value", safeCommanderRank), pad, h, safeCommanderRank);

            if (hasEstablishedSquad) {
                String squadName = Moci_PilotManager.getSquadName(captain.getId(), true);
                String safeSquadName = escapeTooltipFormat(squadName);
                entry.addPara(csFormat("fleet_label_squad", "编队: {value}", "value", safeSquadName), pad, h, safeSquadName);
            } else {
                entry.addPara(csText("fleet_squad_unformed", "编队: 未成立"), Misc.getGrayColor(), pad);
            }

            String hullName = ship.getHullSpec().getHullNameWithDashClass();
            String safeHullName = escapeTooltipFormat(hullName);
            entry.addPara(csFormat("fleet_label_ship", "舰船: {value}", "value", safeHullName),
                    pad, Misc.getGrayColor(), safeHullName);
            itemPanel.addUIElement(entry).inTL(infoX, yPos);
            float rowHeight = Math.max(ENTRY_HEIGHT, entry.getHeightSoFar());

            yPos += rowHeight + opad;
        }

        // 行高可能因长名字换行而变高，按实际累计高度收口
        itemPanel.getPosition().setSize(width - 8f, Math.max(yPos, itemPanelHeight));
        info.addCustom(itemPanel, 0);
    }

    private boolean hasSquadPage() {
        if (!ContentRegistry.squadDirectories().isEmpty()) return true;
        CampaignFleetAPI player = Global.getSector().getPlayerFleet();
        if (player == null || player.getFleetData() == null) return false;
        for (FleetMemberAPI ship : player.getFleetData().getMembersListCopy()) {
            if (hasCombatSquadSystem(ship)) return true;
        }
        return false;
    }

    private List<FleetMemberAPI> getTrackedShips(CampaignFleetAPI fleet) {
        List<FleetMemberAPI> tracked = new ArrayList<>();
        for (FleetMemberAPI ship : fleet.getFleetData().getMembersListCopy()) {
            if (hasCombatSquadSystem(ship)) tracked.add(ship);
        }
        return tracked;
    }

    private boolean hasCombatSquadSystem(FleetMemberAPI ship) {
        return ship != null && ship.getVariant() != null && ship.getVariant().hasHullMod("Moci_CombatSquad");
    }

    private boolean hasEstablishedSquad(PersonAPI squadLeader) {
        if (squadLeader == null || squadLeader.isDefault() || squadLeader.getId() == null) {
            return false;
        }
        String squadName = Moci_PilotManager.getSquadName(squadLeader.getId(), true);
        int squadSize = Moci_PilotManager.getSquadSize(squadLeader.getId());
        return (squadName != null && !squadName.trim().isEmpty()) || squadSize > 0;
    }

    private void logUnformedSquadDiagnostics(FleetMemberAPI ship, String entryPoint) {
        PersonAPI captain = ship != null ? ship.getCaptain() : null;
        boolean hasCombatSquad = hasCombatSquadSystem(ship);
        String captainId = captain != null ? captain.getId() : null;
        String squadName = captainId != null ? Moci_PilotManager.getSquadName(captainId, true) : null;
        int squadSize = captainId != null ? Moci_PilotManager.getSquadSize(captainId) : 0;
        boolean pilotSystemEnabled = Moci_CombatSquadPilotConfig.isPilotSystemEnabled();
        boolean dynamicPilotsEnabled = Moci_CombatSquadPilotConfig.useDynamicPilots();
        boolean formed = hasCombatSquad
                && captain != null
                && !captain.isDefault()
                && ((squadName != null && !squadName.trim().isEmpty()) || squadSize > 0);
        if (formed) {
            return;
        }

        List<String> reasons = new ArrayList<String>();
        if (ship == null) {
            reasons.add("舰船未找到");
        } else if (!hasCombatSquad) {
            reasons.add("未安装Moci_CombatSquad船插");
        }
        if (captain == null) {
            reasons.add("舰船没有舰长");
        } else {
            if (captain.isDefault()) {
                reasons.add("舰长是默认军官");
            }
            if (captainId == null) {
                reasons.add("舰长ID为空");
            } else {
                if (!pilotSystemEnabled) {
                    reasons.add("机师系统已关闭，不会创建持久化编队");
                } else if (!dynamicPilotsEnabled) {
                    reasons.add("动态机师模式已关闭，使用默认小队，不创建军官专属编队");
                }
                if (squadName == null || squadName.trim().isEmpty()) {
                    reasons.add("持久化编队名称为空");
                }
                if (squadSize <= 0) {
                    reasons.add("持久化编队人数为0");
                }
            }
        }

        String hullId = ship != null && ship.getHullSpec() != null ? ship.getHullSpec().getHullId() : null;
        String variantId = ship != null && ship.getVariant() != null ? ship.getVariant().getHullVariantId() : null;
        Global.getLogger(this.getClass()).info("[MOCI_COMBAT_SQUAD_INTEL] 未成立小队诊断"
                + " | entryPoint=" + entryPoint
                + " | shipId=" + safeLogValue(ship != null ? ship.getId() : null)
                + " | shipName=" + safeLogValue(ship != null ? ship.getShipName() : null)
                + " | hullId=" + safeLogValue(hullId)
                + " | variantId=" + safeLogValue(variantId)
                + " | hasCombatSquad=" + hasCombatSquad
                + " | captainId=" + safeLogValue(captainId)
                + " | captainName=" + safeLogValue(captain != null ? captain.getNameString() : null)
                + " | captainIsDefault=" + (captain != null && captain.isDefault())
                + " | pilotSystemEnabled=" + pilotSystemEnabled
                + " | dynamicPilotsEnabled=" + dynamicPilotsEnabled
                + " | squadName=" + safeLogValue(squadName)
                + " | squadSize=" + squadSize
                + " | reasons=" + reasons);
    }

    private List<String> getPortraitOptionsForCommander(PersonAPI squadLeader) {
        for (ManagementPageProvider provider : PAGES.values()) {
            List<String> options = provider.pilotPortraits(squadLeader);
            if (!options.isEmpty()) return options;
        }
        List<String> portraits = new ArrayList<>();
        for (Gender gender : Gender.values()) {
            if (Misc.getCommissionFaction() != null) {
                for (String portrait : Misc.getCommissionFaction().getPortraits(gender).getItems()) {
                    if (!portraits.contains(portrait)) {
                        portraits.add(portrait);
                    }
                }
            }
            for (String portrait : Global.getSector().getPlayerFaction().getPortraits(gender).getItems()) {
                if (!portraits.contains(portrait)) {
                    portraits.add(portrait);
                }
            }
        }
        return portraits;
    }

    private FleetMemberAPI findShipByOfficer(PersonAPI officer) {
        if (officer == null || Global.getSector() == null || Global.getSector().getPlayerFleet() == null) {
            return null;
        }
        for (FleetMemberAPI ship : Global.getSector().getPlayerFleet().getFleetData().getMembersListCopy()) {
            if (ship != null && ship.getCaptain() == officer) {
                return ship;
            }
        }
        return null;
    }

    private FleetMemberAPI findFleetMemberById(String memberId) {
        if (memberId == null || Global.getSector() == null || Global.getSector().getPlayerFleet() == null) {
            return null;
        }
        for (FleetMemberAPI candidate : Global.getSector().getPlayerFleet().getFleetData().getMembersListCopy()) {
            if (candidate != null && memberId.equals(candidate.getId())) {
                return candidate;
            }
        }
        return null;
    }

    private String safeLogValue(String value) {
        return value == null ? "<null>" : value;
    }

    /**
     * 创建编队详情视图
     */
    protected void createSquadView(CustomPanelAPI panel, TooltipMakerAPI info, float width, PersonAPI squadLeader) {
        float pad = 3;
        float opad = 10;
        Color h = Misc.getHighlightColor();
        if (squadLeader == null || squadLeader.getId() == null)
            return;
        String commanderId = squadLeader.getId();

        // 编队名称修改区域
        List<Object> squadParams = new ArrayList<Object>();
        squadParams.add(squadLeader);
        // 360px 约能放下 22 个汉字；原来 200px 时较长的编队名只能看到一半
        TextFieldAPI squadName = info.addTextField(360f, pad);
        String currentSquadName = Moci_PilotManager.getSquadName(commanderId, true);
        if (currentSquadName != null && !currentSquadName.isEmpty()) {
            squadName.setText(currentSquadName);
        }
        squadParams.add(squadName);
        ButtonAPI renameBtn = info.addButton(csText("squad_button_rename", "重命名编队"), squadParams, 160, 20, opad);

        int numItems = Moci_PilotManager.getSquadSize(commanderId);

        if (numItems <= 0) {
            info.addPara(csText("squad_empty", "此编队暂无机师成员。"), Misc.getGrayColor(), pad);
            info.addButton(csText("common_back", "返回"), "back_to_fleet", 120, TAB_BUTTON_HEIGHT, opad);
            return;
        }

        // 宽面板用七列，窄面板把编辑区移到机师信息下面，保留全部操作。
        float shipWidth = 60; // 第0列：舰船图标
        float portraitWidth = 80; // 第1列：头像
        float infoWidth = 150; // 第2列：基本信息（姓名、呼号、等级）
        float skillWidth = 110; // 第3列：技能显示
        float labelWidth = 80; // 第4列：标签文字（修改姓名:、修改呼号:）
        float inputWidth = 200; // 第5列：输入框
        float buttonWidth = 100; // 第6列：按钮
        float colGap = 12; // 列间距

        float totalWidth = width - 20f;
        float detailsWidth = shipWidth + portraitWidth + infoWidth + skillWidth + colGap * 3f;
        float editWidth = labelWidth + inputWidth + buttonWidth + colGap * 2f;
        boolean stacked = totalWidth < detailsWidth + colGap + editWidth + 10f;
        float editOffset = stacked ? 140f : 0f;
        float heightPerItem = ENTRY_HEIGHT + 80f + editOffset;
        CustomPanelAPI itemPanel = panel.createCustomPanel(totalWidth, heightPerItem * numItems, null);
        float yPos = opad;

        for (int i = 0; i < numItems; i++) {
            PersonAPI pilot = Moci_PilotManager.getPilot(commanderId, i, true);
            String callsign = Moci_PilotManager.getCallsign(commanderId, i, true);

            if (pilot == null)
                continue;
            float currentX = 4;

            // 第0列：舰船图标（简化版）
            createSimpleShipColumn(itemPanel, squadLeader, i, currentX, yPos, shipWidth, ENTRY_HEIGHT);
            currentX += shipWidth + colGap;

            // 第1列：头像
            TooltipMakerAPI portraitColumn = itemPanel.createUIElement(portraitWidth, ENTRY_HEIGHT, false);
            portraitColumn.addImage(pilot.getPortraitSprite(), ENTRY_HEIGHT, 0);
            itemPanel.addUIElement(portraitColumn).inTL(currentX, yPos);

            TooltipMakerAPI portraitBtnHolder = itemPanel.createUIElement(portraitWidth, 20, false);
            ButtonAPI portraitBtn = portraitBtnHolder.addButton(csText("pilot_button_portrait", "换头像"), i, (int) portraitWidth - 4, 16, 0);
            itemPanel.addUIElement(portraitBtnHolder).inTL(currentX, yPos + ENTRY_HEIGHT + 4);
            currentX += portraitWidth + colGap;

            // 第2列：基本信息（姓名、呼号、等级）+ 经验条
            TooltipMakerAPI infoColumn = itemPanel.createUIElement(infoWidth, ENTRY_HEIGHT + 40, true);
            infoColumn.setParaFontDefault();
            infoColumn.addPara(csFormat("pilot_label_name", "姓名: {value}", "value", pilot.getName().getFullName()),
                    pad, h, pilot.getName().getFullName());

            if (callsign == null || callsign.isEmpty()) {
                callsign = csFormat("pilot_default_callsign", "机师-{index}", "index", String.valueOf(i + 1));
            }
            infoColumn.addPara(csFormat("pilot_label_callsign", "呼号: {value}", "value", callsign), pad, h, callsign);

            int level = pilot.getStats().getLevel();
            float experience = Moci_PilotManager.getExperience(commanderId, i, true);
            String levelText = String.valueOf(level);
            infoColumn.addPara(csFormat("pilot_label_level", "等级: {value}", "value", levelText), pad, h, levelText);

            // 经验条显示
            float nextLevelExp = getExperienceForLevel(level + 1);
            // 检查是否可以升级
            boolean canLevelUp = experience >= nextLevelExp && level < Moci_PilotTraining.MAX_LEVEL;
            Color expColor = canLevelUp ? Misc.getHighlightColor() : Misc.getGrayColor();

            infoColumn.addPara(level >= Moci_PilotTraining.MAX_LEVEL ? csText("dialog_exp_max", "经验值：已满级")
                    : csFormat("pilot_label_exp", "经验: {current} / {next}",
                    "current", String.format("%.0f", experience), "next", String.format("%.0f", nextLevelExp)),
                    expColor, 2f);

            itemPanel.addUIElement(infoColumn).inTL(currentX, yPos);
            currentX += infoWidth + colGap;

            // 第3列：技能显示
            TooltipMakerAPI skillColumn = itemPanel.createUIElement(skillWidth, ENTRY_HEIGHT + 40, true);
            skillColumn.setParaFontDefault();
            skillColumn.addPara(csText("pilot_section_skills", "技能:"), h, 5f);

            try {
                com.fs.starfarer.api.characters.MutableCharacterStatsAPI stats = pilot.getStats();
                java.util.List<com.fs.starfarer.api.characters.MutableCharacterStatsAPI.SkillLevelAPI> skillList = new java.util.ArrayList<>(
                        stats.getSkillsCopy());

                int eliteSkills = Misc.getNumEliteSkills(pilot);
                int maxElite = Moci_PilotTraining.calculatePilotMaxEliteSkills(pilot);
                skillColumn.addPara(csFormat("pilot_label_elite_skills", "精英技能: {current} / {max}",
                        "current", String.valueOf(eliteSkills), "max", String.valueOf(maxElite)), 2f, h, "" + eliteSkills);

                int displayedSkills = 0;
                for (com.fs.starfarer.api.characters.MutableCharacterStatsAPI.SkillLevelAPI skillLevel : skillList) {
                    if (displayedSkills >= 7)
                        break;
                    if (skillLevel.getLevel() <= 0)
                        continue;
                    try {
                        String skillId = skillLevel.getSkill().getId();
                        String skillName = skillLevel.getSkill().getName();
                        float skillLvl = skillLevel.getLevel();
                        boolean isElite = skillLvl >= 2;

                        String skillText = skillName;
                        Color skillColor = isElite ? Misc.getStoryOptionColor() : Misc.getTextColor();

                        if (isElite) {
                            skillColumn.addPara(skillText, 2f, skillColor, skillText);
                        } else {
                            skillColumn.addPara(skillText, skillColor, 2f);
                        }
                        displayedSkills++;
                    } catch (Exception skillEx) {
                        // 忽略无效技能
                    }
                }

                if (displayedSkills == 0) {
                    skillColumn.addPara(csText("pilot_no_skills", "无技能"), Misc.getGrayColor(), 2f);
                }
            } catch (Exception ex) {
                skillColumn.addPara(csText("pilot_skill_error", "技能数据错误"), Misc.getGrayColor(), 2f);
            }

            itemPanel.addUIElement(skillColumn).inTL(currentX, yPos);
            currentX += skillWidth + colGap;

            if (stacked) currentX = 4f;
            float editY = yPos + editOffset;
            // 第4列：标签文字
            TooltipMakerAPI labelColumn = itemPanel.createUIElement(labelWidth, ENTRY_HEIGHT, true);
            labelColumn.setParaFontDefault();
            labelColumn.addPara(csText("pilot_edit_name", "修改姓名:"), h, 20);
            labelColumn.addPara(csText("pilot_edit_callsign", "修改呼号:"), h, 15);

            itemPanel.addUIElement(labelColumn).inTL(currentX, editY);
            currentX += labelWidth + colGap;

            // 第5列：输入框区域（姓、名、呼号三个输入框各自用独立容器定位）

            // 姓名输入 - 姓和名在同一行，但放在输入框列中
            TooltipMakerAPI nameInputHolder = itemPanel.createUIElement(inputWidth, 20, false);
            TextFieldAPI lastNameField = nameInputHolder.addTextField(90f, 0); // 增加姓输入框宽度到90像素
            lastNameField.setText(pilot.getName().getLast());
            itemPanel.addUIElement(nameInputHolder).inTL(currentX, editY + 18);

            TooltipMakerAPI firstNameHolder = itemPanel.createUIElement(90f, 20, false); // 增加名输入框容器宽度
            TextFieldAPI firstNameField = firstNameHolder.addTextField(90f, 0); // 增加名输入框宽度到90像素
            firstNameField.setText(pilot.getName().getFirst());
            itemPanel.addUIElement(firstNameHolder).inTL(currentX + 100, editY + 18); // 调整位置，增加间距

            // 呼号输入框
            TooltipMakerAPI callsignInputHolder = itemPanel.createUIElement(inputWidth, 20, false);
            TextFieldAPI callsignField = callsignInputHolder.addTextField(inputWidth - 10, 0); // 减少边距，增加可用宽度
            if (callsign != null)
                callsignField.setText(callsign);
            itemPanel.addUIElement(callsignInputHolder).inTL(currentX, editY + 50);

            currentX += inputWidth + colGap;

            // 第6列：按钮区域 - 与输入框对齐
            // 舰船指派按钮 - 第一行
            TooltipMakerAPI shipAssignHolder = itemPanel.createUIElement(buttonWidth, 20, false);
            List<Object> assignParams = new ArrayList<>();
            assignParams.add(commanderId);
            assignParams.add(i);
            assignParams.add("assign_ship");
            ButtonAPI assignBtn = shipAssignHolder.addButton(csText("pilot_button_assign_ship", "指派舰船"), assignParams, (int) buttonWidth - 4, 16, 0);
            itemPanel.addUIElement(shipAssignHolder).inTL(currentX, editY); // 第一行位置

            // 修改姓名按钮
            TooltipMakerAPI nameButtonHolder = itemPanel.createUIElement(buttonWidth, 20, false);
            List<Object> nameParams = new ArrayList<>();
            nameParams.add(commanderId);
            nameParams.add(i);
            nameParams.add(lastNameField);
            nameParams.add(firstNameField);
            ButtonAPI nameBtn = nameButtonHolder.addButton(csText("pilot_button_rename_name", "修改姓名"), nameParams, (int) buttonWidth - 4, 16, 0);
            itemPanel.addUIElement(nameButtonHolder).inTL(currentX, editY + 18); // 与姓名输入框对齐

            // 修改呼号按钮
            TooltipMakerAPI callsignButtonHolder = itemPanel.createUIElement(buttonWidth, 20, false);
            List<Object> callsignParams = new ArrayList<Object>();
            callsignParams.add(squadLeader);
            callsignParams.add(i);
            callsignParams.add(callsignField);
            ButtonAPI callsignBtn = callsignButtonHolder.addButton(csText("pilot_button_rename_callsign", "修改呼号"), callsignParams, (int) buttonWidth - 4, 16,
                    0);
            itemPanel.addUIElement(callsignButtonHolder).inTL(currentX, editY + 50); // 与呼号输入框对齐

            // 升级按钮 - 放在与换头像按钮的同一行（第三行）
            if (canLevelUp) {
                TooltipMakerAPI upgradeBtnHolder = itemPanel.createUIElement(buttonWidth, 20, false);
                List<Object> upgradeParams = new ArrayList<>();
                upgradeParams.add(commanderId);
                upgradeParams.add(i);
                upgradeParams.add("skill_selection"); // 改为技能选择模式
                ButtonAPI upgradeBtn = upgradeBtnHolder.addButton(csText("pilot_button_upgrade", "升级"), upgradeParams, (int) buttonWidth - 4, 16, 0);
                itemPanel.addUIElement(upgradeBtnHolder).inTL(currentX, editY + 80); // 第三行位置
            }

            // 精英化按钮 - 在升级按钮下方（第四行）
            // 检查是否有精英化点数可用
            int maxElite = Moci_PilotTraining.calculatePilotMaxEliteSkills(pilot);
            int currentEliteSkills = com.fs.starfarer.api.util.Misc.getNumEliteSkills(pilot);
            boolean canElite = currentEliteSkills < maxElite;

            if (canElite) {
                TooltipMakerAPI eliteBtnHolder = itemPanel.createUIElement(buttonWidth, 20, false);
                List<Object> eliteParams = new ArrayList<>();
                eliteParams.add(commanderId);
                eliteParams.add(i);
                eliteParams.add("elite_selection"); // 精英化选择模式
                ButtonAPI eliteBtn = eliteBtnHolder.addButton(csText("pilot_button_elite", "精英化"), eliteParams, (int) buttonWidth - 4, 16, 0);
                itemPanel.addUIElement(eliteBtnHolder).inTL(currentX, editY + 104); // 第四行位置
            }

            yPos += heightPerItem; // 使用新的增大间距
        }

        info.addCustom(itemPanel, 0);

        // 头像选择面板
        FactionAPI fc = getFactionForUIColors();
        Color base = fc.getBaseUIColor();
        Color bg = fc.getDarkUIColor();

        if (selectingPortraitIdx != null) {
            info.addPara(csText("portrait_select_prompt", "请选择新头像："), Misc.getHighlightColor(), 10f);

            List<String> portraits = getPortraitOptionsForCommander(squadLeader);

            int cols = Math.max(1, Math.min(11, (int) ((width - 20f) / 76f)));
            int rows = Math.max(1, (int) Math.ceil(portraits.size() / (float) cols));
            float portraitSize = 70f;
            float portraitGap = 6f;

            float gridWidth = cols * (portraitSize + portraitGap);
            float gridHeight = rows * (portraitSize + portraitGap);
            CustomPanelAPI portraitPanel = panel.createCustomPanel(gridWidth, gridHeight, null);

            float yGridPos = 0;
            int portraitIndex = 0;

            for (int r = 0; r < rows; r++) {
                float xGridPos = 0;
                for (int c = 0; c < cols; c++) {
                    if (portraitIndex >= portraits.size())
                        break;

                    String portrait = portraits.get(portraitIndex);

                    // 可点击的头像按钮
                    TooltipMakerAPI portraitContainer = portraitPanel.createUIElement(portraitSize, portraitSize,
                            false);
                    List<Object> params = new ArrayList<>();
                    params.add(squadLeader);
                    params.add(selectingPortraitIdx);
                    params.add(portrait);

                    ButtonAPI portraitBtn = portraitContainer.addAreaCheckbox("", params,
                            Misc.getBasePlayerColor(), Misc.getDarkPlayerColor(), Misc.getBrightPlayerColor(),
                            (int) portraitSize, (int) portraitSize, 0);

                    portraitPanel.addUIElement(portraitContainer).inTL(xGridPos, yGridPos);

                    // 在按钮上叠加头像图片
                    TooltipMakerAPI portraitImage = portraitPanel.createUIElement(portraitSize, portraitSize, false);
                    portraitImage.addImage(portrait, portraitSize, 0);
                    portraitPanel.addUIElement(portraitImage).inTL(xGridPos, yGridPos);

                    xGridPos += portraitSize + portraitGap;
                    portraitIndex++;
                }
                yGridPos += portraitSize + portraitGap;
            }

            info.addCustom(portraitPanel, 10);
            info.addButton(csText("common_cancel", "取消"), "portrait_cancel", 80, TAB_BUTTON_HEIGHT, 10);
        }

        // 技能选择面板
        if (selectingSkillIdx != null) {
            PersonAPI upgradePilot = Moci_PilotManager.getPilot(selectingCommanderId, selectingSkillIdx, true);
            if (upgradePilot != null) {
                if (eliteOnlyMode) {
                    // 纯精英化模式：只显示可精英化的技能
                    info.addPara(csFormat("upgrade_prompt_elite", "机师 {name} 精英化！请选择要精英化的技能：",
                            "name", upgradePilot.getName().getFullName()), Misc.getHighlightColor(), 10f);
                } else {
                    // 升级模式：只显示可学习的新技能
                    info.addPara(csFormat("upgrade_prompt_learn", "机师 {name} 升级！请选择要学习的技能：",
                            "name", upgradePilot.getName().getFullName()), Misc.getHighlightColor(), 10f);
                }

                // 获取可用技能列表（只在非精英化模式显示）
                List<String> availableSkills = getAvailableSkills(upgradePilot);

                if (!eliteOnlyMode && !availableSkills.isEmpty()) {
                    // 计算网格布局
                    int cols = Math.max(1, Math.min(8, (int) ((width - 20f) / 84f)));
                    int rows = (int) Math.ceil(availableSkills.size() / (float) cols);
                    float skillIconSize = 64f; // 技能图标大小
                    float skillNameHeight = 20f; // 技能名称高度
                    float skillCellWidth = skillIconSize + 10f; // 每个技能单元宽度
                    float skillCellHeight = skillIconSize + skillNameHeight + 5f; // 每个技能单元高度
                    float skillGap = 10f;

                    float gridWidth = cols * (skillCellWidth + skillGap);
                    float gridHeight = rows * (skillCellHeight + skillGap);
                    CustomPanelAPI skillPanel = panel.createCustomPanel(gridWidth, gridHeight, null);

                    float yGridPos = 0;
                    int skillIndex = 0;

                    for (int r = 0; r < rows; r++) {
                        float xGridPos = 0;
                        for (int c = 0; c < cols; c++) {
                            if (skillIndex >= availableSkills.size())
                                break;

                            String skillId = availableSkills.get(skillIndex);
                            String skillName = Global.getSettings().getSkillSpec(skillId).getName();
                            String skillIcon = Global.getSettings().getSkillSpec(skillId).getSpriteName();

                            // 技能图标按钮
                            TooltipMakerAPI skillContainer = skillPanel.createUIElement(skillCellWidth, skillCellHeight,
                                    false);

                            // 创建技能图标按钮
                            List<Object> params = new ArrayList<>();
                            params.add(selectingCommanderId);
                            params.add(selectingSkillIdx);
                            params.add(skillId);
                            params.add("learn_skill");

                            ButtonAPI skillBtn = skillContainer.addAreaCheckbox("", params,
                                    Misc.getBasePlayerColor(), Misc.getDarkPlayerColor(), Misc.getBrightPlayerColor(),
                                    (int) skillIconSize, (int) skillIconSize, 0);

                            skillPanel.addUIElement(skillContainer).inTL(xGridPos, yGridPos);

                            // 在按钮上叠加技能图标
                            TooltipMakerAPI skillIconHolder = skillPanel.createUIElement(skillIconSize, skillIconSize,
                                    false);
                            skillIconHolder.addImage(skillIcon, skillIconSize, 0);
                            skillPanel.addUIElement(skillIconHolder).inTL(xGridPos, yGridPos);

                            // 技能名称（居中显示）
                            TooltipMakerAPI skillNameHolder = skillPanel.createUIElement(skillCellWidth,
                                    skillNameHeight, false);
                            skillNameHolder.addSectionHeading(skillName, Alignment.MID, 0);
                            skillPanel.addUIElement(skillNameHolder).inTL(xGridPos, yGridPos + skillIconSize + 2);

                            xGridPos += skillCellWidth + skillGap;
                            skillIndex++;
                        }
                        yGridPos += skillCellHeight + skillGap;
                    }

                    info.addCustom(skillPanel, 10);
                }

                // 精英化仅由独立按钮进入，不占用升级时学习新技能的机会。
                List<String> eliteableSkills = eliteOnlyMode ? getEliteableSkills(upgradePilot) : new ArrayList<>();
                if (!eliteableSkills.isEmpty()) {
                    // 纯精英化模式：使用技能图标显示可精英化技能
                    int eliteCols = Math.max(1, Math.min(8, (int) ((width - 20f) / 84f)));
                    int eliteRows = (int) Math.ceil(eliteableSkills.size() / (float) eliteCols);
                    float eliteIconSize = 64f; // 精英技能图标大小
                    float eliteNameHeight = 30f; // 精英技能名称高度（包含"精英化"前缀）
                    float eliteCellWidth = eliteIconSize + 10f; // 每个精英技能单元宽度
                    float eliteCellHeight = eliteIconSize + eliteNameHeight + 5f; // 每个精英技能单元高度
                    float eliteGap = 10f;

                    float eliteGridWidth = eliteCols * (eliteCellWidth + eliteGap);
                    float eliteGridHeight = eliteRows * (eliteCellHeight + eliteGap);
                    CustomPanelAPI elitePanel = panel.createCustomPanel(eliteGridWidth, eliteGridHeight, null);

                    float yElitePos = 0;
                    int eliteIndex = 0;

                    for (int r = 0; r < eliteRows; r++) {
                        float xElitePos = 0;
                        for (int c = 0; c < eliteCols; c++) {
                            if (eliteIndex >= eliteableSkills.size())
                                break;

                            String skillId = eliteableSkills.get(eliteIndex);
                            String skillName = Global.getSettings().getSkillSpec(skillId).getName();
                            String skillIcon = Global.getSettings().getSkillSpec(skillId).getSpriteName();

                            // 精英技能图标按钮
                            TooltipMakerAPI eliteContainer = elitePanel.createUIElement(eliteCellWidth,
                                    eliteCellHeight, false);

                            // 创建精英技能图标按钮
                            List<Object> eliteParams = new ArrayList<>();
                            eliteParams.add(selectingCommanderId);
                            eliteParams.add(selectingSkillIdx);
                            eliteParams.add(skillId);
                            eliteParams.add("elite_only");

                            ButtonAPI eliteBtn = eliteContainer.addAreaCheckbox("", eliteParams,
                                    Misc.getPositiveHighlightColor(), Misc.getDarkPlayerColor(),
                                    Misc.getBrightPlayerColor(),
                                    (int) eliteIconSize, (int) eliteIconSize, 0);

                            elitePanel.addUIElement(eliteContainer).inTL(xElitePos, yElitePos);

                            // 在按钮上叠加技能图标（带金色边框表示精英化）
                            TooltipMakerAPI eliteIconHolder = elitePanel.createUIElement(eliteIconSize,
                                    eliteIconSize, false);
                            eliteIconHolder.addImage(skillIcon, eliteIconSize, 0);
                            elitePanel.addUIElement(eliteIconHolder).inTL(xElitePos, yElitePos);

                            // 精英技能名称
                            TooltipMakerAPI eliteNameHolder = elitePanel.createUIElement(eliteCellWidth,
                                    eliteNameHeight, false);
                            eliteNameHolder.addSectionHeading(skillName, Alignment.MID, 0);
                            eliteNameHolder.addPara("  " + csText("upgrade_elite_tag", "精英化"), 0,
                                    Misc.getPositiveHighlightColor(), csText("upgrade_elite_tag", "精英化"));
                            elitePanel.addUIElement(eliteNameHolder).inTL(xElitePos, yElitePos + eliteIconSize + 2);

                            xElitePos += eliteCellWidth + eliteGap;
                            eliteIndex++;
                        }
                        yElitePos += eliteCellHeight + eliteGap;
                    }

                    info.addCustom(elitePanel, 10);
                } else if (eliteOnlyMode) {
                    // 精英化模式但没有可精英化技能
                    info.addPara(csText("upgrade_no_elite", "该机师暂无可精英化的技能"), Misc.getGrayColor(), 5f);
                }

                String cancelText = eliteOnlyMode
                        ? csText("upgrade_cancel_elite", "取消精英化")
                        : csText("upgrade_cancel_upgrade", "取消升级");
                info.addButton(cancelText, "skill_cancel", 80, TAB_BUTTON_HEIGHT, 10);
            }
        }

        // 返回按钮
        info.addButton(csText("common_back", "返回"), "back_to_fleet", base, bg, 120, TAB_BUTTON_HEIGHT, 10);

    }

    /**
     * 显示当前选中舰船的小队详情（无小队时显示提示信息）
     */
    private void createSelectedShipSquadView(CustomPanelAPI panel, TooltipMakerAPI info, float width, float opad, Color h) {
        FleetMemberAPI ship = findFleetMemberById(selectedSquadShipId);
        if (ship == null) {
            info.addPara(csText("detail_missing_ship", "目标舰船不存在，可能已离开舰队。"), Misc.getNegativeHighlightColor(), 8f);
            info.addButton(csText("common_back", "返回"), "back_to_fleet", 120, TAB_BUTTON_HEIGHT, 10f);
            return;
        }

        String shipName = ship.getShipName();
        String safeShipName = escapeTooltipFormat(shipName == null ? csText("detail_unnamed_ship", "未命名舰船") : shipName);
        info.addPara(csFormat("detail_ship_label", "舰船: {value}", "value", safeShipName), opad, h, safeShipName);

        PersonAPI squadLeader = ship.getCaptain();
        boolean hasShipSquad = hasCombatSquadSystem(ship)
                && squadLeader != null
                && !squadLeader.isDefault()
                && hasEstablishedSquad(squadLeader);
        if (!hasShipSquad) {
            info.addPara(csText("detail_no_squad", "该舰船当前未成立小队。"), Misc.getGrayColor(), 8f);
            info.addPara(csFormat("detail_no_squad_hint", "请先安装 {mod} 并分配非默认军官，随后在战役中完成小队初始化。",
                    "mod", Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t003", "CombatSquad 船插")), 4f, h, Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t003", "CombatSquad 船插"));
            info.addButton(csText("common_back", "返回"), "back_to_fleet", 120, TAB_BUTTON_HEIGHT, 10f);
            return;
        }

        String squadName = Moci_PilotManager.getSquadName(squadLeader.getId(), true);
        if (squadName != null && !squadName.isEmpty()) {
            String safeSquadName = escapeTooltipFormat(squadName);
            info.addPara(csFormat("detail_title_named", "编队详情: {value}", "value", safeSquadName), 6f, h, safeSquadName);
        } else {
            String safeCommanderName = escapeTooltipFormat(squadLeader.getNameString());
            info.addPara(csFormat("detail_title_by_commander", "编队详情: {value}的编队",
                    "value", safeCommanderName), 6f, h, safeCommanderName);
        }
        createSquadView(panel, info, width, squadLeader);
    }

    private String escapeTooltipFormat(String text) {
        return text == null ? "" : text.replace("%", "%%");
    }

    private String csText(String key, String fallback) {
        return Moci_CombatSquadTextRegistry.getText(key, fallback);
    }

    private String csFormat(String key, String fallback, String... replacements) {
        return Moci_CombatSquadTextRegistry.format(key, fallback, replacements);
    }

    /**
     * 获取机师可学习的技能列表
     */
    public static List<String> getAvailableSkills(PersonAPI pilot) {
        return Moci_PilotTraining.availableSkills(pilot);
    }

    /**
     * 获取可以精英化的技能列表
     */
    private List<String> getEliteableSkills(PersonAPI pilot) {
        List<String> eliteableSkills = new ArrayList<>();

        // 计算精英技能上限
        int maxElite = Moci_PilotTraining.calculatePilotMaxEliteSkills(pilot);
        int currentEliteSkills = com.fs.starfarer.api.util.Misc.getNumEliteSkills(pilot);

        // 如果已达到精英技能上限，不能再精英化
        if (currentEliteSkills >= maxElite) {
            return eliteableSkills;
        }

        // 检查所有已学习但未精英化的技能
        for (Object skillObj : pilot.getStats().getSkillsCopy()) {
            try {
                com.fs.starfarer.api.characters.MutableCharacterStatsAPI.SkillLevelAPI skill = (com.fs.starfarer.api.characters.MutableCharacterStatsAPI.SkillLevelAPI) skillObj;

                // 只处理已学会（level >= 1）但未精英化（level < 2）的技能
                if (skill.getLevel() >= 1 && skill.getLevel() < 2) {
                    String skillId = skill.getSkill().getId();
                    // 确保技能ID不为空且是有效的技能（而不是技能类别）
                    if (skillId != null && !skillId.isEmpty() &&
                            Global.getSettings().getSkillSpec(skillId) != null) {
                        eliteableSkills.add(skillId);
                    }
                }
            } catch (Exception e) {
                // 忽略无效技能项目
                continue;
            }
        }

        return eliteableSkills;
    }

    /** 使用和小队核心相同的队长配置，按 count 展开。绝不猜测其他内容包的舰体或变体名。 */
    private String defaultWingmanVariant(PersonAPI leader, int index) {
        FleetMemberAPI ship = findShipByOfficer(leader);
        if (ship == null || ship.getHullSpec() == null || index < 0) return null;
        String parent = ship.getHullSpec().getDParentHullId();
        String hullId = parent != null ? parent : ship.getHullSpec().getHullId();
        for (Moci_CombatSquadOfficierManager.SquadMember slot :
                Moci_CombatSquadOfficierManager.getSquadConfigFromFile(hullId)) {
            if (index < slot.count) return slot.variantId;
            index -= slot.count;
        }
        return null;
    }

    private String airTitle() {
        return Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t004", "航空中队管理");
    }

    private void addTabButtons(CustomPanelAPI panel, float width, boolean squads) {
        Map<Object, String> tabs = new LinkedHashMap<>();
        tabs.put(Tab.AIR_SQUADRON, airTitle());
        if (squads) tabs.put(Tab.FLEET, csText("tab_fleet", "编队列表"));
        for (ManagementPageProvider provider : PAGES.values()) tabs.put(provider, provider.title());
        if (squads) tabs.put(Tab.HELP, csText("tab_help", "使用说明"));

        FactionAPI faction = getFactionForUIColors();
        float tabWidth = Math.min(TAB_BUTTON_WIDTH, (width - 4f * (tabs.size() - 1)) / tabs.size());
        float x = 0f;
        for (Map.Entry<Object, String> tab : tabs.entrySet()) {
            TooltipMakerAPI holder = panel.createUIElement(tabWidth, TAB_BUTTON_HEIGHT, false);
            ButtonAPI button = holder.addAreaCheckbox(tab.getValue(), tab.getKey(), faction.getBaseUIColor(),
                    faction.getDarkUIColor(), faction.getBrightUIColor(), tabWidth, TAB_BUTTON_HEIGHT, 0);
            button.setChecked(tab.getKey() == currentTab || tab.getKey() == activeProvider
                    || (tab.getKey() == Tab.FLEET && currentTab == Tab.SQUAD));
            panel.addUIElement(holder).inTL(x, 3f);
            x += tabWidth + 4f;
        }
    }

    private void createAirSquadronView(CustomPanelAPI panel, TooltipMakerAPI info, float width) {
        info.addPara(Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t005", "点击舰长头像，逐机库管理航空中队装配。安装“航空中队管理”船插的母舰会出现在这里。"), 10f);
        boolean available = Moci_FighterLoadoutService.isAvailable();
        if (!available) {
            info.addPara(Moci_FighterLoadoutService.getUnavailableReason(),
                    Misc.getNegativeHighlightColor(), 8f);
        }
        List<FleetMemberAPI> carriers = new ArrayList<>();
        CampaignFleetAPI fleet = Global.getSector().getPlayerFleet();
        if (fleet != null) {
            for (FleetMemberAPI ship : fleet.getFleetData().getMembersListCopy()) {
                if (ship.getVariant() != null
                        && ship.getVariant().hasHullMod(Moci_FighterLoadoutService.HULLMOD_ID)
                        && ship.getStats().getNumFighterBays().getModifiedValue() >= 1f) carriers.add(ship);
            }
        }
        if (carriers.isEmpty()) {
            info.addPara(Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t006", "当前没有安装航空中队管理船插的母舰。该船插无需军官，零 OP，需要非自动化母舰和至少一个非内置机库。"), Misc.getGrayColor(), 12f);
            return;
        }
        float rowHeight = 116f;
        // 与编队列表一致：舰船图纯显示，军官头像作为点击入口
        float shipX = 4f;
        float officerX = shipX + IMAGE_WIDTH + SHIP_COMMANDER_GAP;
        float textX = officerX + IMAGE_WIDTH + IMAGE_DESC_GAP;
        float textWidth = Math.max(100f, width - textX - 16f);
        CustomPanelAPI rows = panel.createCustomPanel(width - 8f, rowHeight * carriers.size(), null);
        float y = 4f;
        for (FleetMemberAPI ship : carriers) {
            List<Object> action = new ArrayList<>();
            action.add("open_air_squadron");
            action.add(ship.getId());

            // 舰船图像（纯显示，与编队列表相同）
            rows.addUIElement(createFleetMemberImageForPanel(rows, ship, IMAGE_WIDTH, ENTRY_HEIGHT)).inTL(shipX, y);

            // 军官头像（点击进入航空中队管理）：areaCheckbox 在下，头像图片居中
            TooltipMakerAPI officerClick = rows.createUIElement(IMAGE_WIDTH, ENTRY_HEIGHT, false);
            officerClick.addAreaCheckbox("", action, Misc.getBasePlayerColor(), Misc.getDarkPlayerColor(),
                    Misc.getBrightPlayerColor(), IMAGE_WIDTH, ENTRY_HEIGHT, 0f).setEnabled(available);
            rows.addUIElement(officerClick).inTL(officerX, y);
            PersonAPI captain = ship.getCaptain();
            PersonAPI portrait = captain != null ? captain : Global.getSector().getPlayerPerson();
            if (portrait != null) rows.addUIElement(createPersonImageForPanel(rows, portrait, IMAGE_WIDTH, ENTRY_HEIGHT))
                    .inTL(officerX, y);
            String captainName = captain != null && !captain.isDefault() ? captain.getNameString() : Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t007", "未分配军官");
            TooltipMakerAPI details = rows.createUIElement(textWidth, rowHeight - 8f, true);
            details.addPara(ship.getShipName(), Misc.getHighlightColor(), 0f);
            details.addPara(ship.getHullSpec().getHullNameWithDashClass(), Misc.getGrayColor(), 3f);
            details.addPara(Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t008", "舰长：") + captainName, Misc.getTextColor(), 3f);
            int installed = 0, editable = 0, modified = 0;
            StringBuilder summary = new StringBuilder();
            if (available) {
                for (Moci_FighterLoadoutService.BayEntry bay : Moci_FighterLoadoutService.collectBays(ship)) {
                    if (bay.wingId() == null || bay.wingId().isEmpty()) continue;
                    installed++;
                    if (bay.eligible() && !bay.builtIn()) editable++;
                    if (Moci_FighterLoadoutService.isCustomWingId(bay.wingId())) modified++;
                    if (summary.length() > 0) summary.append(" / ");
                    summary.append(bay.wing() != null ? bay.wing().getWingName() : bay.wingId());
                }
                details.addPara(Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t009", "联队 ") + installed + Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t010", " · 可装配 ") + editable + Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t011", " · 已改装 ") + modified, 4f);
                details.addPara(summary.length() > 0 ? summary.toString() : Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t012", "尚未安装联队"), Misc.getGrayColor(), 3f);
            } else {
                details.addPara(Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t013", "装配服务暂不可用，舰船及库存保持原状。"), Misc.getGrayColor(), 4f);
            }
            rows.addUIElement(details).inTL(textX, y);
            y += rowHeight;
        }
        info.addCustom(rows, 12f);
    }

    @Override
    public void createLargeDescription(CustomPanelAPI panel, float width, float height) {
        boolean squads = hasSquadPage();
        // 目录可以先于舰船接入，首屏不依赖任何内容包或可选页面。
        if (currentTab == null || !isTabAvailable(squads)) selectTab(Tab.AIR_SQUADRON);
        float contentY = TAB_BUTTON_HEIGHT + 6f;
        float contentHeight = Math.max(100f, height - contentY);
        TooltipMakerAPI info = panel.createUIElement(width, contentHeight, true);
        addTabButtons(panel, width, squads);
        FactionAPI faction = getFactionForUIColors();
        String heading = switch (currentTab) {
            case AIR_SQUADRON -> airTitle();
            case EXTENSION -> activeProvider.title();
            default -> csText("intel_heading", "CombatSquad编队管理系统");
        };
        info.addSectionHeading(heading, faction.getBaseUIColor(), faction.getDarkUIColor(), Alignment.MID, 10f);
        switch (currentTab) {
            case FLEET -> createFleetView(panel, info, width);
            case AIR_SQUADRON -> createAirSquadronView(panel, info, width);
            case SQUAD -> {
                if (selectingShipIdx != null && selectingShipCommanderId != null) {
                    createShipSelectionPanel(panel, info, width);
                } else {
                    createSelectedShipSquadView(panel, info, width, 10f, Misc.getHighlightColor());
                }
            }
            case EXTENSION -> activePage.render(panel, info, width, contentHeight);
            case HELP -> createHelpView(panel, info, width);
        }
        panel.addUIElement(info).inTL(0f, contentY);
    }

    private boolean isTabAvailable(boolean squads) {
        return switch (currentTab) {
            case AIR_SQUADRON -> true;
            case FLEET, SQUAD, HELP -> squads;
            case EXTENSION -> activePage != null && activeProvider != null
                    && PAGES.get(activeProvider.id()) == activeProvider;
        };
    }

    private void selectTab(Tab tab) {
        currentTab = tab;
        activeProvider = null;
        activePage = null;
        selectingPortraitIdx = null;
        selectingSkillIdx = null;
        selectingCommanderId = null;
        selectingShipIdx = null;
        selectingShipCommanderId = null;
        eliteOnlyMode = false;
        selectedSquadShipId = null;
    }

    private void showSquadInline(String memberId, IntelUIAPI ui) {
        selectTab(Tab.SQUAD);
        selectedSquadShipId = memberId;
        FleetMemberAPI ship = findFleetMemberById(memberId);
        logUnformedSquadDiagnostics(ship, "open_from_fleet_list");
        ui.updateUIForItem(this);
    }

    @Override
    public void buttonPressConfirmed(Object buttonId, IntelUIAPI ui) {
        if (buttonId instanceof ManagementPageProvider provider && PAGES.get(provider.id()) == provider) {
            ManagementPageProvider.Page page = Objects.requireNonNull(provider.createPage(this));
            selectTab(Tab.EXTENSION);
            activeProvider = provider;
            activePage = page;
            ui.updateUIForItem(this);
            return;
        }
        if (buttonId instanceof Tab tab && tab != Tab.SQUAD && tab != Tab.EXTENSION) {
            selectTab(tab);
            ui.updateUIForItem(this);
            return;
        }
        if (currentTab == Tab.EXTENSION) {
            if (activePage != null) activePage.buttonPressConfirmed(buttonId, ui);
            return;
        }
        if ("back_to_fleet".equals(buttonId)) {
            selectTab(Tab.FLEET);
            ui.updateUIForItem(this);
            return;
        }
        if ("reset_config".equals(buttonId) && currentTab == Tab.HELP) {
            String result = resetAllSquadData();
            Global.getSector().getCampaignUI().addMessage(result,
                    resetSucceeded ? Misc.getHighlightColor() : Misc.getNegativeHighlightColor());
            if (resetSucceeded) selectTab(Tab.FLEET);
            ui.updateUIForItem(this);
            return;
        }
        if (buttonId instanceof PersonAPI officer) {
            FleetMemberAPI ship = findShipByOfficer(officer);
            showSquadInline(ship != null ? ship.getId() : null, ui);
            return;
        }
        if (buttonId instanceof Integer idx && currentTab == Tab.SQUAD) {
            selectingPortraitIdx = idx;
            selectingSkillIdx = null;
            selectingCommanderId = null;
            eliteOnlyMode = false;
            ui.updateUIForItem(this);
            return;
        }
        if (buttonId instanceof List) {
            List<?> params = (List<?>) buttonId;
            if (!params.isEmpty() && params.get(0) instanceof String) {
                String action = (String) params.get(0);
                if ("open_air_squadron".equals(action) && params.size() >= 2 && params.get(1) instanceof String) {
                    String memberId = (String) params.get(1);
                    FleetMemberAPI carrier = Moci_FighterLoadoutService.findMember(memberId);
                    if (carrier != null && carrier.getVariant() != null
                            && carrier.getVariant().hasHullMod(Moci_FighterLoadoutService.HULLMOD_ID)
                            && carrier.getStats().getNumFighterBays().getModifiedValue() >= 1f
                            && Moci_FighterLoadoutService.isAvailable()) {
                        Moci_AirSquadronDialog.open(ui, this, memberId);
                    } else {
                        String reason = Moci_FighterLoadoutService.getUnavailableReason();
                        Global.getSector().getCampaignUI().addMessage(reason.isEmpty()
                                ? Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t014", "母舰已不在舰队中，或已卸下航空中队管理船插。") : reason,
                                Misc.getNegativeHighlightColor());
                        ui.updateUIForItem(this);
                    }
                    return;
                }
                if ("open_squad".equals(action) && params.size() >= 2 && params.get(1) instanceof String) {
                    String memberId = (String) params.get(1);
                    if (hasCombatSquadSystem(findFleetMemberById(memberId))) {
                        for (ManagementPageProvider provider : PAGES.values()) {
                            if (provider.openSquadDetail(ui, this, memberId, () -> showSquadInline(memberId, ui))) return;
                        }
                    }
                    showSquadInline(memberId, ui);
                    return;
                }
            }
        }
        if (currentTab != Tab.SQUAD) return;
        // 头像选择、呼号修改、编队重命名、机师姓名修改、技能选择处理
        if (buttonId instanceof List) {
            List<?> params = (List<?>) buttonId;
            // 技能选择：参数为[指挥官ID, 机师索引, "skill_selection"]
            if (params.size() == 3 && params.get(0) instanceof String && params.get(1) instanceof Integer
                    && "skill_selection".equals(params.get(2))) {
                String commanderId = (String) params.get(0);
                int pilotIndex = (Integer) params.get(1);

                // 进入技能选择模式
                selectingSkillIdx = pilotIndex;
                selectingCommanderId = commanderId;
                selectingPortraitIdx = null; // 确保不显示头像选择
                eliteOnlyMode = false; // 重置为正常升级模式
                ui.updateUIForItem(this);
                return;
            }
            // 精英化选择：参数为[指挥官ID, 机师索引, "elite_selection"]
            if (params.size() == 3 && params.get(0) instanceof String && params.get(1) instanceof Integer
                    && "elite_selection".equals(params.get(2))) {
                String commanderId = (String) params.get(0);
                int pilotIndex = (Integer) params.get(1);

                // 进入精英化选择模式（只显示可精英化技能）
                selectingSkillIdx = pilotIndex;
                selectingCommanderId = commanderId;
                selectingPortraitIdx = null; // 确保不显示头像选择
                eliteOnlyMode = true; // 设置为纯精英化模式
                ui.updateUIForItem(this);
                return;
            }
            // 学习技能：参数为[指挥官ID, 机师索引, 技能ID, "learn_skill"]
            if (params.size() == 4 && params.get(0) instanceof String && params.get(1) instanceof Integer &&
                    params.get(2) instanceof String && "learn_skill".equals(params.get(3))) {
                String commanderId = (String) params.get(0);
                int pilotIndex = (Integer) params.get(1);
                String skillId = (String) params.get(2);

                applyLearnSkill(commanderId, pilotIndex, skillId);

                // 退出技能选择模式
                selectingSkillIdx = null;
                selectingCommanderId = null;
                eliteOnlyMode = false; // 重置模式标记
                ui.updateUIForItem(this);
                return;
            }
            // 单独精英化技能：参数为[指挥官ID, 机师索引, 技能ID, "elite_only"]
            if (params.size() == 4 && params.get(0) instanceof String && params.get(1) instanceof Integer &&
                    params.get(2) instanceof String && "elite_only".equals(params.get(3))) {
                String commanderId = (String) params.get(0);
                int pilotIndex = (Integer) params.get(1);
                String skillId = (String) params.get(2);

                applyEliteOnly(commanderId, pilotIndex, skillId);

                // 退出技能选择模式
                selectingSkillIdx = null;
                selectingCommanderId = null;
                eliteOnlyMode = false; // 重置模式标记
                ui.updateUIForItem(this);
                return;
            }
            // 头像选择：参数为[指挥官, 机师索引, 头像路径]
            if (params.size() == 3 && params.get(0) instanceof PersonAPI && params.get(1) instanceof Integer
                    && params.get(2) instanceof String) {
                PersonAPI squadLeader = (PersonAPI) params.get(0);
                int idx = (Integer) params.get(1);
                String portrait = (String) params.get(2);
                applyPilotPortrait(squadLeader.getId(), idx, portrait);
                selectingPortraitIdx = null;
                ui.updateUIForItem(this);
                return;
            }
            // 呼号修改
            if (params.size() == 3 && params.get(0) instanceof PersonAPI && params.get(1) instanceof Integer
                    && params.get(2) instanceof TextFieldAPI) {
                PersonAPI squadLeader = (PersonAPI) params.get(0);
                int idx = (Integer) params.get(1);
                TextFieldAPI text = (TextFieldAPI) params.get(2);
                applyPilotCallsign(squadLeader, idx, text.getText());
                ui.updateUIForItem(this);
                return;
            }
            // 编队重命名
            if (params.size() == 2 && params.get(0) instanceof PersonAPI && params.get(1) instanceof TextFieldAPI) {
                PersonAPI squadLeader = (PersonAPI) params.get(0);
                TextFieldAPI newName = (TextFieldAPI) params.get(1);
                applySquadName(squadLeader, newName.getText());
                ui.updateUIForItem(this);
                return;
            }
            // 机师姓名修改：参数为[指挥官ID, 机师索引, 姓Field, 名Field]
            if (params.size() == 4 && params.get(0) instanceof String && params.get(1) instanceof Integer
                    && params.get(2) instanceof TextFieldAPI && params.get(3) instanceof TextFieldAPI) {
                String commanderId = (String) params.get(0);
                int idx = (Integer) params.get(1);
                TextFieldAPI lastNameField = (TextFieldAPI) params.get(2);
                TextFieldAPI firstNameField = (TextFieldAPI) params.get(3);
                applyPilotName(commanderId, idx, lastNameField.getText(), firstNameField.getText());
                ui.updateUIForItem(this);
                return;
            }
        }
        // 头像选择取消
        if ("portrait_cancel".equals(buttonId)) {
            selectingPortraitIdx = null;
            ui.updateUIForItem(this);
            return;
        }

        // 技能选择取消
        if ("skill_cancel".equals(buttonId)) {
            selectingSkillIdx = null;
            selectingCommanderId = null;
            eliteOnlyMode = false; // 重置模式标记
            ui.updateUIForItem(this);
            return;
        }

        // 舰船选择取消
        if ("ship_cancel".equals(buttonId)) {
            selectingShipIdx = null;
            selectingShipCommanderId = null;
            ui.updateUIForItem(this);
            return;
        }

        // 处理列表参数按钮
        if (buttonId instanceof List) {
            List<?> params = (List<?>) buttonId;

            // 舰船还原按钮：参数为[指挥官ID, 机师索引, "restore_ship"]
            if (params.size() == 3 && params.get(0) instanceof String && params.get(1) instanceof Integer
                    && "restore_ship".equals(params.get(2))) {
                String commanderId = (String) params.get(0);
                int pilotIndex = (Integer) params.get(1);

                applyRestoreShip(commanderId, pilotIndex);

                ui.updateUIForItem(this);
                return;
            }

            // 舰船指派按钮：参数为[指挥官ID, 机师索引, "assign_ship"]
            if (params.size() == 3 && params.get(0) instanceof String && params.get(1) instanceof Integer
                    && "assign_ship".equals(params.get(2))) {
                String commanderId = (String) params.get(0);
                int pilotIndex = (Integer) params.get(1);

                // 进入舰船选择模式
                selectingShipIdx = pilotIndex;
                selectingShipCommanderId = commanderId;
                selectingPortraitIdx = null; // 确保不显示头像选择
                selectingSkillIdx = null; // 确保不显示技能选择
                ui.updateUIForItem(this);
                return;
            }

            // 选择舰船：参数为[指挥官ID, 机师索引, FleetMemberAPI, "select_ship"]
            if (params.size() == 4 && params.get(0) instanceof String && params.get(1) instanceof Integer &&
                    params.get(2) instanceof FleetMemberAPI && "select_ship".equals(params.get(3))) {
                String commanderId = (String) params.get(0);
                int pilotIndex = (Integer) params.get(1);
                FleetMemberAPI ship = (FleetMemberAPI) params.get(2);

                applyAssignShip(commanderId, pilotIndex, ship);

                // 退出舰船选择模式
                selectingShipIdx = null;
                selectingShipCommanderId = null;
                ui.updateUIForItem(this);
                return;
            }
        }

        Global.getLogger(this.getClass()).warn("未处理的按钮事件: " + buttonId);
    }



    // 内嵌页与扩展弹窗共用的编队操作和查询。

    /** 升级并学习技能（升级按钮 → 学习）。成功时发与旧页面相同的提示条。 */
    public boolean applyLearnSkill(String commanderId, int pilotIndex, String skillId) {
        PersonAPI pilot = Moci_PilotManager.getPilot(commanderId, pilotIndex, true);
        if (pilot == null || skillId == null) return false;
        boolean success = Moci_PilotTraining.upgrade(commanderId, pilotIndex, true, skillId);
        if (success) {
            postPilotSkillMessage("msg_learn_skill_success", "机师 {pilot} (呼号: {callsign}) 升级并学习了技能: {skill}",
                    pilot, commanderId, pilotIndex, skillId);
        }
        return success;
    }

    /** 单独精英化（不升级等级），规则在 Moci_PilotTraining.elitePilotSkill。 */
    public boolean applyEliteOnly(String commanderId, int pilotIndex, String skillId) {
        PersonAPI pilot = Moci_PilotManager.getPilot(commanderId, pilotIndex, true);
        if (pilot == null || skillId == null) return false;
        boolean success = Moci_PilotTraining.elitePilotSkill(commanderId, pilotIndex, skillId, true);
        if (success) {
            postPilotSkillMessage("msg_elite_only_success", "机师 {pilot} (呼号: {callsign}) 精英化了技能: {skill}",
                    pilot, commanderId, pilotIndex, skillId);
        }
        return success;
    }

    private void postPilotSkillMessage(String key, String fallback, PersonAPI pilot, String commanderId,
            int pilotIndex, String skillId) {
        String skillName = Global.getSettings().getSkillSpec(skillId).getName();
        String callsign = Moci_PilotManager.getCallsign(commanderId, pilotIndex, true);
        Global.getSector().getCampaignUI().addMessage(
                csFormat(key, fallback,
                        "pilot", pilot.getName().getFullName(),
                        "callsign", callsign,
                        "skill", skillName),
                Misc.getHighlightColor());
    }

    /** 换头像。 */
    public boolean applyPilotPortrait(String commanderId, int pilotIndex, String portrait) {
        PersonAPI pilot = Moci_PilotManager.getPilot(commanderId, pilotIndex, true);
        if (pilot == null || portrait == null) return false;
        pilot.setPortraitSprite(portrait);
        return true;
    }

    /** 改呼号（空白忽略）。 */
    public boolean applyPilotCallsign(PersonAPI squadLeader, int pilotIndex, String newCallsign) {
        if (squadLeader == null || newCallsign == null || newCallsign.trim().isEmpty()) return false;
        Global.getSector().getPersistentData()
                .put("moci_combatSquad_callsign_" + pilotIndex + "_" + squadLeader.getId(), newCallsign.trim());
        return true;
    }

    /** 编队改名（空白忽略）。 */
    public boolean applySquadName(PersonAPI squadLeader, String newSquadName) {
        if (squadLeader == null || newSquadName == null || newSquadName.trim().isEmpty()) return false;
        Moci_PilotManager.setSquadName(squadLeader.getId(), newSquadName.trim());
        return true;
    }

    /** 机师改姓名（姓、名都非空才生效）。 */
    public boolean applyPilotName(String commanderId, int pilotIndex, String last, String first) {
        PersonAPI pilot = Moci_PilotManager.getPilot(commanderId, pilotIndex, true);
        if (pilot != null && last != null && first != null && !last.trim().isEmpty()
                && !first.trim().isEmpty()) {
            pilot.setName(
                    new com.fs.starfarer.api.characters.FullName(first, last, pilot.getName().getGender()));
            return true;
        }
        return false;
    }

    /** 还原为默认僚机（自定义舰船归还舰队）。 */
    public boolean applyRestoreShip(String commanderId, int pilotIndex) {
        try {
            Moci_CustomWingmanManager.resetToDefault(commanderId, pilotIndex);

            PersonAPI pilot = Moci_PilotManager.getPilot(commanderId, pilotIndex, true);
            String pilotName = pilot != null ? pilot.getName().getFullName() : csText("pilot_generic", "机师");

            Global.getSector().getCampaignUI().addMessage(
                    csFormat("msg_restore_success", "{pilot} 的舰船已还原为默认配置，自定义舰船已归还舰队",
                            "pilot", pilotName),
                    Misc.getPositiveHighlightColor());
            return true;
        } catch (Exception e) {
            Global.getLogger(this.getClass()).error("舰船还原失败: " + e.getMessage(), e);
            Global.getSector().getCampaignUI().addMessage(
                    csText("msg_restore_fail", "舰船还原失败"),
                    Misc.getNegativeHighlightColor());
            return false;
        }
    }

    /** 指派自定义僚机，规则在 Moci_CustomWingmanManager.assignCustomShip。 */
    public boolean applyAssignShip(String commanderId, int pilotIndex, FleetMemberAPI ship) {
        if (ship == null) return false;
        boolean success = Moci_CustomWingmanManager.assignCustomShip(commanderId, pilotIndex, ship);

        if (success) {
            String shipName = ship.getHullSpec().getHullNameWithDashClass();
            PersonAPI pilot = Moci_PilotManager.getPilot(commanderId, pilotIndex, true);
            String pilotName = pilot != null ? pilot.getName().getFullName() : csText("pilot_generic", "机师");

            Global.getSector().getCampaignUI().addMessage(
                    csFormat("msg_assign_success", "已将{ship}指派给{pilot}",
                            "ship", shipName, "pilot", pilotName),
                    Misc.getPositiveHighlightColor());
        } else {
            Global.getLogger(this.getClass()).warn("舰船指派失败 - 指挥官ID: " + commanderId
                    + ", 机师索引: " + pilotIndex
                    + ", 舰船: " + ship.getHullSpec().getHullNameWithDashClass());
            Global.getSector().getCampaignUI().addMessage(
                    csText("msg_assign_fail", "舰船指派失败，可能不符合条件"),
                    Misc.getNegativeHighlightColor());
        }
        return success;
    }

    /** 升级时可学习的新技能。 */
    public List<String> listLearnableSkills(PersonAPI pilot) { return getAvailableSkills(pilot); }
    /** 可精英化的技能（已达精英上限时为空）。 */
    public List<String> listEliteableSkills(PersonAPI pilot) { return getEliteableSkills(pilot); }
    /** 换头像候选。 */
    public List<String> listPortraitOptions(PersonAPI squadLeader) { return getPortraitOptionsForCommander(squadLeader); }
    /** 升到 level 所需经验。 */
    public float experienceForLevel(int level) { return getExperienceForLevel(level); }
    /** 舰队里按 ID 找舰船。 */
    public FleetMemberAPI fleetMemberById(String memberId) { return findFleetMemberById(memberId); }
    /** 舰船是否装了作战小队船插。 */
    public boolean shipHasCombatSquad(FleetMemberAPI ship) { return ship != null && hasCombatSquadSystem(ship); }
    /** 队长是否已成立小队。 */
    public boolean squadEstablished(PersonAPI squadLeader) { return squadLeader != null && hasEstablishedSquad(squadLeader); }
    /** 机师当前僚机的显示舰船（自定义优先，否则默认配置）。 */
    public List<FleetMemberAPI> wingmanDisplayShips(PersonAPI squadLeader, int pilotIndex) {
        Moci_CustomWingmanManager.CustomWingmanShip custom =
                Moci_CustomWingmanManager.getCustomWingmanShip(squadLeader.getId(), pilotIndex);
        if (custom != null && custom.variantConfig != null) {
            return List.of(Global.getFactory().createFleetMember(FleetMemberType.SHIP, custom.variantConfig));
        }
        String variant = custom != null ? custom.variantId : defaultWingmanVariant(squadLeader, pilotIndex);
        if (variant == null || !Global.getSettings().doesVariantExist(variant)) return List.of();
        return List.of(Global.getFactory().createFleetMember(FleetMemberType.SHIP, variant));
    }
    /** 机师当前僚机名称（自定义取 displayName，否则型号名）。 */
    public String wingmanDisplayName(PersonAPI squadLeader, int pilotIndex) {
        Moci_CustomWingmanManager.CustomWingmanShip custom =
                Moci_CustomWingmanManager.getCustomWingmanShip(squadLeader.getId(), pilotIndex);
        if (custom != null && custom.displayName != null) return custom.displayName;
        List<FleetMemberAPI> ships = wingmanDisplayShips(squadLeader, pilotIndex);
        if (!ships.isEmpty() && ships.get(0).getHullSpec() != null) return ships.get(0).getHullSpec().getHullName();
        return csText("ship_name_unknown", "未知舰船");
    }
    /** 机师是否用了自定义僚机。 */
    public boolean wingmanIsCustom(PersonAPI squadLeader, int pilotIndex) {
        return Moci_CustomWingmanManager.getCustomWingmanShip(squadLeader.getId(), pilotIndex) != null;
    }
    /** 自定义僚机部署点是否超过队长机（与编队页的「DP超出」同一判断）。 */
    public boolean wingmanDpExceeded(PersonAPI squadLeader, int pilotIndex) {
        Moci_CustomWingmanManager.CustomWingmanShip custom =
                Moci_CustomWingmanManager.getCustomWingmanShip(squadLeader.getId(), pilotIndex);
        if (custom == null) return false;
        FleetMemberAPI commanderShip = findShipByOfficer(squadLeader);
        if (commanderShip == null || commanderShip.getHullSpec() == null) return false;
        return custom.deploymentPoints > (int) commanderShip.getHullSpec().getSuppliesToRecover();
    }
    /** 可指派给该编队的候选舰船。 */
    public List<FleetMemberAPI> listAssignableShips(String commanderId) {
        return Moci_CustomWingmanManager.getAssignableShips(commanderId);
    }

    @Override
    public boolean doesButtonHaveConfirmDialog(Object buttonId) {
        return currentTab == Tab.HELP && "reset_config".equals(buttonId);
    }

    @Override
    public void createConfirmationPrompt(Object buttonId, TooltipMakerAPI prompt) {
        if ("reset_config".equals(buttonId)) {
            // 提示语属于确认框正文；getConfirmText 只决定"确认"按钮上显示的字
            prompt.addPara(csText("confirm_reset", "确认重置所有配置？此操作将清除所有机师数据！"),
                    Misc.getNegativeHighlightColor(), 0f);
            prompt.addPara(csText("confirm_reset_detail", "会清除所有作战小队的机师、编队名、呼号、经验和自定义僚机配置，"
                    + "已指派给僚机的舰船先归还舰队。之后机师会在下次需要时重新生成。此操作无法撤销。"),
                    Misc.getGrayColor(), 6f);
            return;
        }
        super.createConfirmationPrompt(buttonId, prompt);
    }

    /** 持久化数据里作战小队相关键的公共前缀（Moci_PilotManager / Moci_PilotTraining / Moci_CustomWingmanManager 都用它）。 */
    private static final String SQUAD_DATA_PREFIX = "moci_combatSquad_";
    /** 被指派为僚机、暂时移出舰队的舰船存放键，见 Moci_CustomWingmanManager.REMOVED_SHIP_KEY。 */
    private static final String SQUAD_REMOVED_SHIP_PREFIX = data.hullmods.combatsquad.Moci_StoredWingmen.PREFIX;
    /** 最近一次「重置所有配置」是否成功，只用来给结果提示选颜色。 */
    private transient boolean resetSucceeded;

    /** 归还后逐个核实原舰。核心可能已删暂存键，不能仅凭键消失认定归还成功。 */
    private String resetAllSquadData() {
        resetSucceeded = false;
        Map<String, Object> data = Global.getSector().getPersistentData();
        Map<String, FleetMemberAPI> originals = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : data.entrySet()) {
            if (!(entry.getKey() instanceof String key) || !key.startsWith(SQUAD_REMOVED_SHIP_PREFIX)) continue;
            if (!(entry.getValue() instanceof FleetMemberAPI ship)) {
                Global.getLogger(getClass()).warn("[MOCI_COMBAT_SQUAD_INTEL] 无效的舰船暂存记录 " + key);
                return csText("reset_invalid_ship", "舰船暂存记录异常，已取消重置。");
            }
            originals.put(key, ship);
        }
        int stored = originals.size();
        if (stored > 0) {
            CampaignFleetAPI player = Global.getSector().getPlayerFleet();
            if (player == null || player.getFleetData() == null) return resetAborted(stored);
            Moci_CustomWingmanManager.emergencyCleanupAllStoredShips();
            Set<FleetMemberAPI> returned = Collections.newSetFromMap(new IdentityHashMap<>());
            returned.addAll(player.getFleetData().getMembersListCopy());
            for (Map.Entry<String, FleetMemberAPI> original : originals.entrySet()) {
                if (!returned.contains(original.getValue())) {
                    data.put(original.getKey(), original.getValue());
                }
            }
        }
        // 归还失败、部分完成或归还过程中新增了暂存记录，都保留配置供下次重试。
        int left = 0;
        for (Object raw : data.keySet()) {
            if (raw instanceof String key && key.startsWith(SQUAD_REMOVED_SHIP_PREFIX)) left++;
        }
        if (left > 0) return resetAborted(left);
        int removed = 0;
        for (Object raw : new ArrayList<>(data.keySet())) {
            if (raw instanceof String key && key.startsWith(SQUAD_DATA_PREFIX)) {
                data.remove(key);
                removed++;
            }
        }
        Global.getLogger(this.getClass()).info("[MOCI_COMBAT_SQUAD_INTEL] 已重置所有配置：归还舰船 " + stored
                + " 艘，清除数据 " + removed + " 项");
        resetSucceeded = true;
        return csFormat("reset_done", "已重置所有配置：归还舰船 {ships} 艘，清除数据 {count} 项。",
                "ships", String.valueOf(stored), "count", String.valueOf(removed));
    }

    private String resetAborted(int left) {
        Global.getLogger(getClass()).warn("[MOCI_COMBAT_SQUAD_INTEL] 重置中止：还有 " + left + " 艘僚机舰船没能归还舰队");
        return csFormat("reset_aborted", "重置没有执行：还有 {count} 艘僚机舰船没能归还舰队，请稍后再试。",
                "count", String.valueOf(left));
    }

    @Override
    public String getConfirmText(Object buttonId) {
        if ("reset_config".equals(buttonId)) {
            return csText("confirm_reset_button", "重置");
        }
        return super.getConfirmText(buttonId);
    }

    @Override
    public String getIcon() {
        return Global.getSettings().getHullModSpec(Moci_FighterLoadoutService.HULLMOD_ID).getSpriteName();
    }

    @Override
    public Set<String> getIntelTags(SectorMapAPI map) {
        Set<String> tags = super.getIntelTags(map);
        if (hasSquadPage()) tags.add(csText("tag_squad_management", "编队管理"));
        tags.add(csText("tag_wing_management", "中队管理"));
        return tags;
    }

    @Override
    public boolean isHidden() {
        return false;
    }

    /**
     * 标签页枚举
     */
    public enum Tab {
        FLEET, SQUAD, AIR_SQUADRON, HELP, EXTENSION
    }

    /**
     * 创建舰船选择面板
     * 显示可指派给指定机师的舰船列表
     */
    private void createShipSelectionPanel(CustomPanelAPI panel, TooltipMakerAPI info, float width) {
        if (selectingShipIdx == null || selectingShipCommanderId == null)
            return;

        float pad = 3;
        float opad = 10;
        Color h = Misc.getHighlightColor();

        // 获取机师信息
        PersonAPI pilot = Moci_PilotManager.getPilot(selectingShipCommanderId, selectingShipIdx, true);
        String callsign = Moci_PilotManager.getCallsign(selectingShipCommanderId, selectingShipIdx, true);

        if (pilot == null) {
            Global.getLogger(this.getClass()).warn("无法找到机师信息 - 指挥官ID: " + selectingShipCommanderId
                    + ", 机师索引: " + selectingShipIdx);
            info.addPara(csText("msg_missing_pilot", "错误：无法找到机师信息"), Misc.getNegativeHighlightColor(), opad);
            info.addButton(csText("common_cancel", "取消"), "ship_cancel", 120, 20, opad);
            return;
        }

        // 标题
        String pilotName = pilot.getName().getFullName();
        if (callsign != null && !callsign.isEmpty()) {
            pilotName += csFormat("ship_select_callsign_suffix", " (呼号: {value})", "value", callsign);
        }
        info.addPara(csFormat("ship_select_prompt", "为机师 {name} 选择舰船：", "name", pilotName), opad, h, pilotName);

        // 获取可指派的舰船列表
        List<FleetMemberAPI> assignableShips = Moci_CustomWingmanManager.getAssignableShips(selectingShipCommanderId);

        if (assignableShips.isEmpty()) {
            info.addPara(csText("ship_select_empty", "没有可指派的舰船。舰船必须是护卫舰且部署点低于队长机。"),
                    Misc.getGrayColor(), opad);
            info.addButton(csText("common_cancel", "取消"), "ship_cancel", 120, 20, opad);
            return;
        }

        // 根据面板宽度每行最多显示 4 艘船。
        int shipsPerRow = Math.max(1, Math.min(4, (int) ((width - 40f) / 150f)));
        float shipItemWidth = (width - 40) / shipsPerRow; // 减去边距
        float shipItemHeight = 150; // 增加高度：图像 + 文字 + 按钮的高度

        CustomPanelAPI shipGridPanel = panel.createCustomPanel(width - 20,
                ((assignableShips.size() + shipsPerRow - 1) / shipsPerRow) * (shipItemHeight + 10), null);

        int currentRow = 0;
        int currentCol = 0;

        for (FleetMemberAPI ship : assignableShips) {
            float xPos = currentCol * shipItemWidth;
            float yPos = currentRow * (shipItemHeight + 10);

            // 创建单个舰船项目面板
            createShipSelectionItem(shipGridPanel, ship, xPos, yPos, shipItemWidth, shipItemHeight);

            currentCol++;
            if (currentCol >= shipsPerRow) {
                currentCol = 0;
                currentRow++;
            }
        }

        info.addCustom(shipGridPanel, opad);

        info.addButton(csText("ship_select_cancel", "取消选择"), "ship_cancel", 120, 20, opad);
    }

    /**
     * 创建单个舰船选择项目
     *
     * @param panel  父面板
     * @param ship   舰船
     * @param xPos   X位置
     * @param yPos   Y位置
     * @param width  宽度
     * @param height 高度
     */
    private void createShipSelectionItem(CustomPanelAPI panel, FleetMemberAPI ship,
            float xPos, float yPos, float width, float height) {
        // 舰船图像 - 容器只取图像本身的宽度（80 + 左右各 5 的内边距），居中放进格子，
        // 不再用整格宽度的容器再右移，否则最右一列的容器会伸出网格之外
        TooltipMakerAPI shipImage = panel.createUIElement(90f, 80, false);
        List<FleetMemberAPI> singleShip = new ArrayList<>();
        singleShip.add(ship);
        shipImage.addShipList(1, 1, 80, Misc.getButtonTextColor(), singleShip, 0f); // 增大图像尺寸
        panel.addUIElement(shipImage).inTL(xPos + (width - 90f) / 2, yPos + 5); // 居中显示

        // 舰船信息文字
        TooltipMakerAPI shipInfo = panel.createUIElement(width, 50, false);

        // 第一行：舰船的命名（玩家自定义的名字）
        String shipCustomName = ship.getShipName(); // 舰船的命名
        if (shipCustomName == null || shipCustomName.isEmpty()) {
            shipCustomName = csText("ship_name_unnamed", "未命名");
        }
        shipInfo.addPara(shipCustomName, Misc.getTextColor(), 0);

        // 第二行：舰船名（Hull名称）+ DP（DP高亮显示）
        String shipHullName = ship.getHullSpec().getHullName(); // 舰船名
        int dp = (int) ship.getDeploymentPointsCost();
        String dpLabel = csText("ship_dp_label", "DP:");
        String infoText = shipHullName + " " + dpLabel + dp;
        // Color dpColor = Misc.getHighlightColor(); // 使用金色高亮
        shipInfo.addPara(infoText, 2f, Misc.getHighlightColor(), dpLabel + dp); // 高亮DP部分

        panel.addUIElement(shipInfo).inTL(xPos, yPos + 90); // 调整位置

        // 选择按钮 - 更往下，避免重叠
        TooltipMakerAPI buttonHolder = panel.createUIElement(width, 20, false);
        List<Object> params = new ArrayList<>();
        params.add(selectingShipCommanderId);
        params.add(selectingShipIdx);
        params.add(ship);
        params.add("select_ship");

        ButtonAPI selectBtn = buttonHolder.addButton(csText("ship_select_button", "选择"), params, (int) (width - 10), 18, 0);
        panel.addUIElement(buttonHolder).inTL(xPos + 5, yPos + height - 20); // 更往下
    }

    /**
     * 显示舰船图标、状态和自定义舰船的还原按钮。
     *
     * @param itemPanel   父面板
     * @param squadLeader 编队指挥官
     * @param pilotIndex  机师索引
     * @param currentX    X坐标
     * @param yPos        Y坐标
     * @param shipWidth   列宽度
     * @param entryHeight 条目高度
     */
    private void createSimpleShipColumn(CustomPanelAPI itemPanel, PersonAPI squadLeader, int pilotIndex,
            float currentX, float yPos, float shipWidth, float entryHeight) {
        String commanderId = squadLeader.getId();

        Moci_CustomWingmanManager.CustomWingmanShip customShip = Moci_CustomWingmanManager
                .getCustomWingmanShip(commanderId, pilotIndex);
        boolean isCustom = customShip != null;
        List<FleetMemberAPI> shipList = wingmanDisplayShips(squadLeader, pilotIndex);

        // 舰船图标显示 - 稍微向下移动，与上端有距离
        TooltipMakerAPI shipColumn = itemPanel.createUIElement(shipWidth, entryHeight, false);
        if (!shipList.isEmpty()) {
            shipColumn.addShipList(1, 1, shipWidth, Misc.getButtonTextColor(), shipList, 0f);
        } else {
            // 如果无法创建舰船图像，显示占位符
            shipColumn.addPara(csText("ship_placeholder_1", "舰船"), Misc.getGrayColor(), 0);
            shipColumn.addPara(csText("ship_placeholder_2", "图像"), Misc.getGrayColor(), 0);
            shipColumn.addPara(csText("ship_placeholder_3", "缺失"), Misc.getGrayColor(), 0);
        }
        itemPanel.addUIElement(shipColumn).inTL(currentX, yPos + 8); // 向下移动8像素

        // 舰船名称显示 - 更靠近舰船图像，高亮显示
        TooltipMakerAPI nameHolder = itemPanel.createUIElement(shipWidth + 40, 16, false);

        // 获取舰船名称用于显示
        String shipDisplayName;
        if (customShip != null) {
            // 自定义舰船显示自定义名称
            shipDisplayName = customShip.displayName;
        } else {
            // 默认舰船显示Hull名称
            if (!shipList.isEmpty()) {
                shipDisplayName = shipList.get(0).getHullSpec().getHullName();
            } else {
                shipDisplayName = csText("ship_name_unknown", "未知舰船");
            }
        }

        // 检查DP是否超出
        boolean dpExceeded = false;
        if (customShip != null) {
            // 获取当前队长机的DP
            FleetMemberAPI commanderShip = findShipByOfficer(squadLeader);
            if (commanderShip != null) {
                int commanderDP = (int) commanderShip.getHullSpec().getSuppliesToRecover();
                int wingmanDP = customShip.deploymentPoints;
                dpExceeded = wingmanDP > commanderDP;
            }
        }

        // 根据DP状态和自定义状态确定颜色
        Color nameColor;
        if (dpExceeded) {
            nameColor = Misc.getNegativeHighlightColor(); // DP超出时显示红色
        } else if (isCustom) {
            nameColor = Misc.getHighlightColor(); // 自定义舰船显示高亮色
        } else {
            nameColor = Misc.getTextColor(); // 默认舰船显示普通颜色
        }

        // 显示舰船名称（如果DP超出，名称会变红）
        nameHolder.addPara(shipDisplayName, 0, nameColor, shipDisplayName);

        if (dpExceeded) {
            // 添加DP超出警告
            nameHolder.addPara(csText("ship_dp_exceeded", "DP超出！"), 2f,
                    Misc.getNegativeHighlightColor(), csText("ship_dp_exceeded", "DP超出！"));
        }

        itemPanel.addUIElement(nameHolder).inTL(currentX, yPos + entryHeight + 10); // 更靠近图像

        // 如果是自定义舰船，添加"还原"按钮
        if (isCustom) {
            TooltipMakerAPI restoreBtnHolder = itemPanel.createUIElement(60, 16, false);
            List<Object> restoreParams = new ArrayList<>();
            restoreParams.add(commanderId);
            restoreParams.add(pilotIndex);
            restoreParams.add("restore_ship");
            ButtonAPI restoreBtn = restoreBtnHolder.addButton(csText("ship_button_restore", "还原"), restoreParams, 58, 14, 0);
            itemPanel.addUIElement(restoreBtnHolder).inTL(currentX, yPos + entryHeight + 28); // 在名称下方
        }
    }

    /**
     * 创建使用说明页面
     */
    protected void createHelpView(CustomPanelAPI panel, TooltipMakerAPI info, float width) {
        float pad = 3;
        float opad = 10;
        Color h = Misc.getHighlightColor();
        Color bad = Misc.getNegativeHighlightColor();
        Color t = Misc.getTextColor();
        Color w = Misc.getNegativeHighlightColor();
        Color g = Misc.getGrayColor();

        info.addSectionHeading(csText("help_heading", "CombatSquad 编队系统使用说明"), Alignment.MID, opad);

        info.addPara(csText("help_section_concept", "基本概念"), opad, h, csText("help_section_concept", "基本概念"));
        info.addPara(csFormat("help_concept_1",
                "- {system} 是一个机师编队管理系统，允许玩家为安装了 {mod} 船插的舰船配置僚机编队",
                "system", "CombatSquad", "mod", "CombatSquad"), pad, h, "CombatSquad", "CombatSquad");
        info.addPara(csFormat("help_concept_2",
                "- 编队由一名 {leader} 和最多 {count} 名 {wingman} 组成",
                "leader", Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t015", "指挥官（队长机）"), "count", "2", "wingman", Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t016", "僚机")), pad, h, Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t015", "指挥官（队长机）"), "2", Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t016", "僚机"));
        info.addPara(csFormat("help_concept_3",
                "- {wingman} 会在战斗中自动跟随 {leader} 行动，提供 {support1} 和 {support2}",
                "wingman", Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t016", "僚机"), "leader", Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t017", "队长机"), "support1", Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t018", "火力支援"), "support2", Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t019", "护航")),
                pad, h, Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t016", "僚机"), Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t017", "队长机"), Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t018", "火力支援"), Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t019", "护航"));

        // 分隔线
        info.addSpacer(5f);
        info.addPara(csText("help_separator", "——————————————————————————————————————————"), g, 0);
        info.addSpacer(5f);

        // 编队组建规则
        info.addPara(csText("help_section_rules", "编队组建规则"), opad, h, csText("help_section_rules", "编队组建规则"));
        info.addPara(csFormat("help_rules_1", "- 队长机必须安装 {mod} 船插", "mod", "CombatSquad"), pad, h, "CombatSquad");
        info.addPara(csFormat("help_rules_2", "- 队长机必须有 {captain} 担任舰长", "captain", Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t020", "非默认军官")), pad, h, Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t020", "非默认军官"));
        info.addPara(csFormat("help_rules_3", "- 编队会自动跟随 {leader} 移动和战斗", "leader", Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t017", "队长机")), pad, h, Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t017", "队长机"));
        info.addPara(csFormat("help_rules_4", "- {wingman}在战斗中不消耗 {dp} 和 {supplies} ",
                "wingman", Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t016", "僚机"), "dp", Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t021", "部署点"), "supplies", Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t022", "补给")), pad, h, Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t016", "僚机"), Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t021", "部署点"), Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t022", "补给"));

        // 分隔线
        info.addSpacer(5f);
        info.addPara(csText("help_separator", "——————————————————————————————————————————"), g, 0);
        info.addSpacer(5f);

        // 僚机选择规则
        info.addPara(csText("help_section_select", "僚机选择规则"), opad, h, csText("help_section_select", "僚机选择规则"));
        info.addPara(csFormat("help_select_1", "- {wingman} 必须是 {size} 级别", "wingman", Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t016", "僚机"), "size", Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t023", "护卫舰")), pad, h, Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t016", "僚机"), Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t023", "护卫舰"));
        info.addPara(csFormat("help_select_2", "- {wingman} 的 {stat} 不能超过 {leader} ",
                "wingman", Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t016", "僚机"), "stat", Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t024", "原始部署点"), "leader", Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t017", "队长机")), pad, h, Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t016", "僚机"), Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t024", "原始部署点"), Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t017", "队长机"));
        info.addPara(csFormat("help_select_3", "- {wingman} 不能有 {captain} ", "wingman", Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t016", "僚机"), "captain", Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t020", "非默认军官")), pad, h, Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t016", "僚机"), Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t020", "非默认军官"));
        info.addPara(csFormat("help_select_4", "- {wingman} 不能是其他编队的 {leader} ", "wingman", Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t016", "僚机"), "leader", Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t017", "队长机")), pad, h, Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t016", "僚机"), Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t017", "队长机"));
        info.addPara(csFormat("help_select_5", "- {wingman} 不能处于封存状态", "wingman", Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t016", "僚机")), pad, h, Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t016", "僚机"));
        info.addPara(csFormat("help_select_6", "- {wingman} 必须是支持的制造商类型", "wingman", Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t016", "僚机")), pad, h, Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t016", "僚机"));

        // 分隔线
        info.addSpacer(5f);
        info.addPara(csText("help_separator", "——————————————————————————————————————————"), g, 0);
        info.addSpacer(5f);

        // 自定义舰船功能
        info.addPara(csText("help_section_custom_ship", "自定义舰船功能"), opad, h, csText("help_section_custom_ship", "自定义舰船功能"));
        info.addPara(csFormat("help_custom_ship_1", "- 可以为每个机师 {assign} 特定的舰船", "assign", Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t025", "指派")), pad, h, Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t025", "指派"));
        info.addPara(csFormat("help_custom_ship_2", "- 指派的舰船会保持完整的 {fit} （武器、船插、改装等）", "fit", Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t026", "装配配置")), pad, h, Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t026", "装配配置"));
        info.addPara(csFormat("help_custom_ship_3", "- 指派后的舰船会从舰队中 {remove} ，当指派新的舰船时，旧的舰船会 {return} ",
                "remove", Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t027", "移除"), "return", Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t028", "自动归还")), pad, h, Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t027", "移除"), Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t028", "自动归还"));
        info.addPara(csFormat("help_custom_ship_4", "- 如果僚机DP超出队长机会导致战斗中 {fail} ", "fail", Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t029", "无法部署")), pad, bad, Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t029", "无法部署"));

        // 分隔线
        info.addSpacer(5f);
        info.addPara(csText("help_separator", "——————————————————————————————————————————"), g, 0);
        info.addSpacer(5f);

        // 机师管理
        info.addPara(csText("help_section_pilot", "机师管理功能"), opad, h, csText("help_section_pilot", "机师管理功能"));
        info.addPara(csFormat("help_pilot_1", "- 可以修改机师的 {name} 和 {callsign} ", "name", Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t030", "姓名"), "callsign", Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t031", "呼号")), pad, h, Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t030", "姓名"), Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t031", "呼号"));
        info.addPara(csFormat("help_pilot_2", "- 可以更换机师 {portrait} ", "portrait", Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t032", "头像")), pad, h, Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t032", "头像"));
        info.addPara(csFormat("help_pilot_3", "- 支持机师 {levelup} 和 {learn} ", "levelup", Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t033", "升级"), "learn", Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t034", "技能学习")), pad, h, Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t033", "升级"), Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t034", "技能学习"));
        info.addPara(csFormat("help_pilot_4", "- 支持技能 {elite} ", "elite", Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t035", "精英化")), pad, h, Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t035", "精英化"));
        info.addPara(csFormat("help_pilot_5", "- 机师经验会在战斗中 {auto_exp} ", "auto_exp", Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t036", "自动积累")), pad, h, Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t036", "自动积累"));

        // 分隔线
        info.addSpacer(5f);
        info.addPara(csText("help_separator", "——————————————————————————————————————————"), g, 0);
        info.addSpacer(5f);

        // 操作说明
        info.addPara(csText("help_section_ops", "操作说明"), opad, h, csText("help_section_ops", "操作说明"));
        info.addPara(csFormat("help_ops_1", "- 在编队列表中点击 {portrait} 进入编队详情", "portrait", Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t037", "'指挥官头像'")), pad, h, Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t037", "'指挥官头像'"));
        info.addPara(csFormat("help_ops_3", "- 点击 {assign_ship} 为机师选择自定义舰船", "assign_ship", Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t039", "'指派舰船'")), pad, h, Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t039", "'指派舰船'"));
        info.addPara(csFormat("help_ops_4", "- 点击 {change_portrait} 为机师选择新头像", "change_portrait", Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t040", "'换头像'")), pad, h, Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t040", "'换头像'"));
        info.addPara(csFormat("help_ops_5", "- 使用输入框和按钮修改机师 {name} 和 {callsign} ", "name", Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t030", "姓名"), "callsign", Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t031", "呼号")), pad, h, Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t030", "姓名"), Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t031", "呼号"));
        info.addPara(csFormat("help_ops_6", "- 当机师经验足够时，点击 {upgrade} 学习新技能", "upgrade", Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t041", "'升级'")), pad, h, Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t041", "'升级'"));
        info.addPara(csFormat("help_ops_7", "- 当有精英化点数时，点击 {elite} 提升技能等级", "elite", Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t042", "'精英化'")), pad, h, Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t042", "'精英化'"));

        // 分隔线
        info.addSpacer(5f);
        info.addPara(csText("help_separator", "——————————————————————————————————————————"), g, 0);
        info.addSpacer(5f);

        // 注意事项
        info.addPara(csText("help_section_notes", "注意事项"), opad, h, csText("help_section_notes", "注意事项"));
        info.addPara(csFormat("help_notes_1", "- 编队数据会 {autosave} ，无需手动操作", "autosave", Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t043", "自动保存")), pad, h, Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t043", "自动保存"));
        info.addPara(csFormat("help_notes_2", "- 战斗中僚机会 {autodeploy} ，无需玩家干预", "autodeploy", Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t044", "自动部署")), pad, h, Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t044", "自动部署"));
        info.addPara(csFormat("help_notes_3", "- 指派的自定义舰船在战斗结束后会 {autoreturn} 到舰队", "autoreturn", Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t028", "自动归还")), pad, h, Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t028", "自动归还"));
        info.addPara(csFormat("help_notes_4", "- 在战斗中队长机被击毁会导致所属的小队开始 {retreat} ", "retreat", Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t045", "撤退")), pad, h, Moci_TextLoader.getText("code_Moci_CombatSquadManagerIntel", "t045", "撤退"));

        // 重置入口（确认框见 doesButtonHaveConfirmDialog / createConfirmationPrompt）
        info.addSpacer(5f);
        info.addPara(csText("help_separator", "——————————————————————————————————————————"), g, 0);
        info.addSpacer(5f);
        info.addPara(csText("help_section_reset", "重置"), Misc.getNegativeHighlightColor(), opad);
        info.addPara(csText("help_reset_squad_hint", "清除作战小队的机师、编队名、呼号、经验和自定义僚机配置。已指派给僚机的舰船会先归还舰队。"),
                g, pad);
        info.addButton(csText("help_reset_button", "重置所有配置"), "reset_config",
                Misc.getNegativeHighlightColor(), Misc.scaleColorOnly(Misc.getNegativeHighlightColor(), 0.35f),
                160, TAB_BUTTON_HEIGHT, pad);

        // 返回按钮
        info.addButton(csText("common_back", "返回"), "back_to_fleet", h, Misc.getDarkPlayerColor(), 120, TAB_BUTTON_HEIGHT, opad);
    }

    public FactionAPI getFactionForUIColors() {
        return Global.getSector().getPlayerFaction();
    }
}
