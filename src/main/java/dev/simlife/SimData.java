package dev.simlife;

import java.util.HashMap;
import java.util.Map;

/** Данные Сима одного игрока (сохраняются в simlife.json в папке мира). */
public class SimData {
    public static final String[] NEEDS = {"hunger", "energy", "hygiene", "fun", "social", "bladder"};

    public boolean created;
    public boolean outfitGiven;
    public boolean toolGiven;
    public String name = "";
    public int color;
    public int aspiration;
    public int trait1;
    public int trait2 = 2;

    public float hunger = 100, energy = 100, hygiene = 100, fun = 100, social = 100, bladder = 100;

    // Дом и город
    public boolean hasHome;
    public int homeX, homeY, homeZ;
    public String townName = "";
    public int townLot;
    public int townBuildings;
    public int townTimer;

    // Ратуша, казна, титул
    public boolean hasHall, hallFailed;
    public int hallTry;
    public int hallX, hallY, hallZ;      // позиция колокола
    public int hallFX, hallFZ;           // площадь перед ратушей
    public int treasury;
    // Ресурсы города (как в MineColonies, но проще), план стройки и счастье
    public int wood = 30, stone = 0, food = 20;
    public int planIdx;
    public int happiness = 60;
    public int taxRate = 1;
    public int titleSeen = -1;
    public java.util.List<int[]> spots = new java.util.ArrayList<>();   // центры участков (куда ходят жители)
    public transient int taxTimer, moveTimer;

    /** Жители-«игроки» (манекены): UUID и точка у их двери. */
    public static class Citizen {
        public String uuid;
        public String name = "";
        public int hx, hz;                 // точка у двери дома
        public String job = "";            // "", farm, lumber, mine, builder
        public int wx, wz;                 // место работы
        public int level = 1;
        public int xp;
    }
    public java.util.List<Citizen> citizens = new java.util.ArrayList<>();

    /** Стройплощадка: чертёж восстанавливается по параметрам, прогресс — счётчик поставленных блоков. */
    public static class Site {
        public String type = "house";
        public int lx, lz, y, ox, oz, variant;
        public int placed, total, woodUsed, stoneUsed;
        public boolean terraformed;
        public String worker = "";
        public transient String blocked = "";
        public transient long msgAt;
        public transient Blueprint bp;
    }
    public java.util.List<Site> sites = new java.util.ArrayList<>();
    public boolean autoGrow = false;
    public transient String pending = "";

    /** Отношения с NPC: UUID жителя -> от -100 до 100. */
    public Map<String, Integer> relations = new HashMap<>();

    public transient int lastFood = -1;
    public transient long lastTalk;
    public transient int warned;

    public Trait t1() { return Trait.byIndex(trait1); }
    public Trait t2() { return Trait.byIndex(trait2); }
    public Aspiration asp() { return Aspiration.byIndex(aspiration); }

    public float get(int i) {
        return switch (i) {
            case 0 -> hunger;
            case 1 -> energy;
            case 2 -> hygiene;
            case 3 -> fun;
            case 4 -> social;
            default -> bladder;
        };
    }

    public void set(int i, float v) {
        v = Math.max(0f, Math.min(100f, v));
        switch (i) {
            case 0 -> hunger = v;
            case 1 -> energy = v;
            case 2 -> hygiene = v;
            case 3 -> fun = v;
            case 4 -> social = v;
            default -> bladder = v;
        }
    }

    public void add(int i, float delta) { set(i, get(i) + delta); }

    /** -1 нет дома, 0 основатель, 1 мэр, 2 великий мэр, 3 губернатор. */
    public int title() {
        if (!hasHome) return -1;
        if (!hasHall) return 0;
        if (townBuildings >= 25) return 3;
        if (townBuildings >= 10) return 2;
        return 1;
    }

    public float talkBonus() { return t1().talk + t2().talk; }

    /** Настроение 0..100. */
    public int mood() {
        float sum = 0;
        int low = 0;
        for (int i = 0; i < 6; i++) {
            float v = get(i);
            sum += v;
            if (v < 10) low++;
        }
        float m = sum / 6f + t1().mood + t2().mood - low * 10f;
        return Math.round(Math.max(0f, Math.min(100f, m)));
    }

    /** 0 = ужасное ... 4 = отличное. */
    public static int moodLevel(int mood) {
        if (mood < 20) return 0;
        if (mood < 40) return 1;
        if (mood < 60) return 2;
        if (mood < 80) return 3;
        return 4;
    }

    public static String relationKey(int r) {
        if (r <= -40) return "enemy";
        if (r <= -10) return "disliked";
        if (r < 15) return "stranger";
        if (r < 45) return "acquaintance";
        if (r < 75) return "friend";
        return "bestfriend";
    }
}
