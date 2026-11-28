package dev.simlife;

/** Черты характера. Множители скорости убывания потребностей и бонусы. */
public enum Trait {
    //     hunger energy fun   social hygiene foodGain talk  mood
    ACTIVE  (1.0f, 0.7f, 1.2f, 1.0f, 1.0f, 1.0f,  0.00f, 0),
    LAZY    (1.0f, 1.4f, 0.8f, 1.0f, 1.0f, 1.0f,  0.00f, 0),
    FRIENDLY(1.0f, 1.0f, 1.0f, 1.4f, 1.0f, 1.0f,  0.10f, 0),
    LONER   (1.0f, 1.0f, 1.0f, 0.6f, 1.0f, 1.0f, -0.10f, 0),
    NEAT    (1.0f, 1.0f, 1.0f, 1.0f, 0.6f, 1.0f,  0.00f, 0),
    GLUTTON (1.4f, 1.0f, 1.0f, 1.0f, 1.0f, 1.3f,  0.00f, 0),
    CHEERFUL(1.0f, 1.0f, 1.0f, 1.0f, 1.0f, 1.0f,  0.00f, 10);

    public final float hunger, energy, fun, social, hygiene, foodGain, talk;
    public final int mood;

    Trait(float hunger, float energy, float fun, float social, float hygiene, float foodGain, float talk, int mood) {
        this.hunger = hunger; this.energy = energy; this.fun = fun; this.social = social;
        this.hygiene = hygiene; this.foodGain = foodGain; this.talk = talk; this.mood = mood;
    }

    public String id() { return name().toLowerCase(); }

    public static Trait byIndex(int i) {
        return values()[Math.floorMod(i, values().length)];
    }
}
