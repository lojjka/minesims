package dev.simlife;

/** Стремление персонажа — постоянный бонус. */
public enum Aspiration {
    //       foodGain socialGain funDecay sleepGain
    CHEF     (1.5f, 1.0f, 1.0f, 1.0f),
    SOCIALITE(1.0f, 1.5f, 1.0f, 1.0f),
    EXPLORER (1.0f, 1.0f, 0.7f, 1.0f),
    HOMEBODY (1.0f, 1.0f, 1.0f, 1.5f);

    public final float foodGain, socialGain, funDecay, sleepGain;

    Aspiration(float foodGain, float socialGain, float funDecay, float sleepGain) {
        this.foodGain = foodGain; this.socialGain = socialGain;
        this.funDecay = funDecay; this.sleepGain = sleepGain;
    }

    public String id() { return name().toLowerCase(); }

    public static Aspiration byIndex(int i) {
        return values()[Math.floorMod(i, values().length)];
    }
}
