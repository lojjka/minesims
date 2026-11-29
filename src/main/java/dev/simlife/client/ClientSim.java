package dev.simlife.client;

import dev.simlife.Net;

/** Последнее состояние Сима, полученное от сервера. */
public final class ClientSim {
    private ClientSim() {}

    public static boolean created;
    public static String name = "";
    public static int mood;
    public static String town = "";
    public static int buildings, treasury, title = -1, taxRate = 1;
    public static int wood, stone, food, citizens, employed, happiness;
    public static String build = "";
    public static final float[] needs = new float[6];

    static void apply(Net.State s) {
        created = s.created();
        name = s.name();
        mood = s.mood();
        town = s.town();
        buildings = s.buildings();
        treasury = s.treasury();
        title = s.title();
        taxRate = s.taxRate();
        wood = s.wood();
        stone = s.stone();
        food = s.food();
        citizens = s.citizens();
        employed = s.employed();
        happiness = s.happiness();
        build = s.build();
        needs[0] = s.hunger();
        needs[1] = s.energy();
        needs[2] = s.hygiene();
        needs[3] = s.fun();
        needs[4] = s.social();
        needs[5] = s.bladder();
    }
}
