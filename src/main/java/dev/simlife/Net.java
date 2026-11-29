package dev.simlife;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** Все сетевые пакеты мода. */
public final class Net {
    private Net() {}

    private static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(SimLife.MOD_ID, path);
    }

    // ---------- S2C: состояние Сима (раз в секунду) ----------
    public record State(boolean created, String name, int color, int aspiration, int trait1, int trait2,
                        float hunger, float energy, float hygiene, float fun, float social, float bladder,
                        int mood, String town, int buildings, int treasury, int title, int taxRate,
                        int wood, int stone, int food, int citizens, int employed, int happiness, String build) implements CustomPacketPayload {
        public static final Type<State> TYPE = new Type<>(id("state"));
        public static final StreamCodec<FriendlyByteBuf, State> CODEC = CustomPacketPayload.codec(State::write, State::read);

        void write(FriendlyByteBuf b) {
            b.writeBoolean(created); b.writeUtf(name, 32);
            b.writeVarInt(color); b.writeVarInt(aspiration); b.writeVarInt(trait1); b.writeVarInt(trait2);
            b.writeFloat(hunger); b.writeFloat(energy); b.writeFloat(hygiene);
            b.writeFloat(fun); b.writeFloat(social); b.writeFloat(bladder);
            b.writeVarInt(mood);
            b.writeUtf(town, 48); b.writeVarInt(buildings); b.writeVarInt(treasury);
            b.writeVarInt(title + 1); b.writeVarInt(taxRate);
            b.writeVarInt(wood); b.writeVarInt(stone); b.writeVarInt(food);
            b.writeVarInt(citizens); b.writeVarInt(employed); b.writeVarInt(happiness);
            b.writeUtf(build, 64);
        }

        static State read(FriendlyByteBuf b) {
            return new State(b.readBoolean(), b.readUtf(32),
                    b.readVarInt(), b.readVarInt(), b.readVarInt(), b.readVarInt(),
                    b.readFloat(), b.readFloat(), b.readFloat(), b.readFloat(), b.readFloat(), b.readFloat(),
                    b.readVarInt(), b.readUtf(48), b.readVarInt(), b.readVarInt(), b.readVarInt() - 1, b.readVarInt(),
                    b.readVarInt(), b.readVarInt(), b.readVarInt(), b.readVarInt(), b.readVarInt(), b.readVarInt(),
                    b.readUtf(64));
        }

        @Override public Type<State> type() { return TYPE; }
    }

    // ---------- S2C: открыть экран создания персонажа ----------
    public record OpenCreation() implements CustomPacketPayload {
        public static final Type<OpenCreation> TYPE = new Type<>(id("open_creation"));
        public static final StreamCodec<FriendlyByteBuf, OpenCreation> CODEC =
                CustomPacketPayload.codec((p, b) -> {}, b -> new OpenCreation());
        @Override public Type<OpenCreation> type() { return TYPE; }
    }

    // ---------- C2S: создать персонажа ----------
    public record Create(String name, int color, int aspiration, int trait1, int trait2) implements CustomPacketPayload {
        public static final Type<Create> TYPE = new Type<>(id("create"));
        public static final StreamCodec<FriendlyByteBuf, Create> CODEC = CustomPacketPayload.codec(Create::write, Create::read);

        void write(FriendlyByteBuf b) {
            b.writeUtf(name, 32);
            b.writeVarInt(color); b.writeVarInt(aspiration); b.writeVarInt(trait1); b.writeVarInt(trait2);
        }

        static Create read(FriendlyByteBuf b) {
            return new Create(b.readUtf(32), b.readVarInt(), b.readVarInt(), b.readVarInt(), b.readVarInt());
        }

        @Override public Type<Create> type() { return TYPE; }
    }

    // ---------- S2C: открыть диалог ----------
    public record OpenDialogue(int entityId, String typeKey, String customName, int relation,
                               String job, int level, String status) implements CustomPacketPayload {
        public static final Type<OpenDialogue> TYPE = new Type<>(id("open_dialogue"));
        public static final StreamCodec<FriendlyByteBuf, OpenDialogue> CODEC = CustomPacketPayload.codec(OpenDialogue::write, OpenDialogue::read);

        void write(FriendlyByteBuf b) {
            b.writeVarInt(entityId); b.writeUtf(typeKey, 128); b.writeUtf(customName, 64); b.writeVarInt(relation + 100);
            b.writeUtf(job, 24); b.writeVarInt(level); b.writeUtf(status, 24);
        }

        static OpenDialogue read(FriendlyByteBuf b) {
            return new OpenDialogue(b.readVarInt(), b.readUtf(128), b.readUtf(64), b.readVarInt() - 100,
                    b.readUtf(24), b.readVarInt(), b.readUtf(24));
        }

        @Override public Type<OpenDialogue> type() { return TYPE; }
    }

    // ---------- C2S: выбранная реплика ----------
    public record DialogueChoice(int entityId, int choice) implements CustomPacketPayload {
        public static final Type<DialogueChoice> TYPE = new Type<>(id("dialogue_choice"));
        public static final StreamCodec<FriendlyByteBuf, DialogueChoice> CODEC = CustomPacketPayload.codec(DialogueChoice::write, DialogueChoice::read);

        void write(FriendlyByteBuf b) { b.writeVarInt(entityId); b.writeVarInt(choice); }
        static DialogueChoice read(FriendlyByteBuf b) { return new DialogueChoice(b.readVarInt(), b.readVarInt()); }

        @Override public Type<DialogueChoice> type() { return TYPE; }
    }

    // ---------- S2C: ответ собеседника ----------
    public record DialogueReply(int entityId, int relation, boolean success, int choice, int variant, int delta) implements CustomPacketPayload {
        public static final Type<DialogueReply> TYPE = new Type<>(id("dialogue_reply"));
        public static final StreamCodec<FriendlyByteBuf, DialogueReply> CODEC = CustomPacketPayload.codec(DialogueReply::write, DialogueReply::read);

        void write(FriendlyByteBuf b) {
            b.writeVarInt(entityId); b.writeVarInt(relation + 100); b.writeBoolean(success);
            b.writeVarInt(choice); b.writeVarInt(variant); b.writeVarInt(delta + 100);
        }

        static DialogueReply read(FriendlyByteBuf b) {
            return new DialogueReply(b.readVarInt(), b.readVarInt() - 100, b.readBoolean(),
                    b.readVarInt(), b.readVarInt(), b.readVarInt() - 100);
        }

        @Override public Type<DialogueReply> type() { return TYPE; }
    }

    // ---------- S2C: меню строительства ("тип:дерево:камень;...") ----------
    public record OpenBuildMenu(String data) implements CustomPacketPayload {
        public static final Type<OpenBuildMenu> TYPE = new Type<>(id("open_build_menu"));
        public static final StreamCodec<FriendlyByteBuf, OpenBuildMenu> CODEC = CustomPacketPayload.codec(OpenBuildMenu::write, OpenBuildMenu::read);

        void write(FriendlyByteBuf b) { b.writeUtf(data, 1024); }
        static OpenBuildMenu read(FriendlyByteBuf b) { return new OpenBuildMenu(b.readUtf(1024)); }

        @Override public Type<OpenBuildMenu> type() { return TYPE; }
    }

    // ---------- C2S: выбрано здание ----------
    public record SelectBuild(String buildType) implements CustomPacketPayload {
        public static final Type<SelectBuild> TYPE = new Type<>(id("select_build"));
        public static final StreamCodec<FriendlyByteBuf, SelectBuild> CODEC = CustomPacketPayload.codec(SelectBuild::write, SelectBuild::read);

        void write(FriendlyByteBuf b) { b.writeUtf(buildType, 32); }
        static SelectBuild read(FriendlyByteBuf b) { return new SelectBuild(b.readUtf(32)); }

        @Override public Type<SelectBuild> type() { return TYPE; }
    }
}
