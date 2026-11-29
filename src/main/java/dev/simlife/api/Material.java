package dev.simlife.api;

/** Из чего «сделан» блок для расчёта стоимости: каждые 10 блоков = 1 ед. со склада города. */
public enum Material {
    WOOD('w'), STONE('s'), FREE('f');

    public final char code;

    Material(char code) { this.code = code; }
}
