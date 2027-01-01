package pl.zorza.mod;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.FaviconTexture;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.resources.Identifier;

import java.util.function.Supplier;

/** Logo bieżącego serwera. W pamięci karty graficznej jest zawsze najwyżej jedno i znika po wyjściu z serwera. */
public final class ServerLogo {
    public static Supplier<ServerData> source = () -> Minecraft.getInstance().getCurrentServer();
    private static byte[] bytes;
    private static FaviconTexture texture;

    static ServerData server() { return source.get(); }

    static Identifier texture() {
        ServerData s = server();
        byte[] now = s == null ? null : s.getIconBytes();
        if (now != bytes) {
            clear();
            bytes = now;
            if (now != null) load(s.ip, now);
        }
        return texture == null ? null : texture.textureLocation();
    }

    /** Obrazek przysyła serwer, więc sprawdzamy go przed użyciem; zły plik oznacza po prostu brak logo. */
    private static void load(String ip, byte[] data) {
        if (ServerData.validateIcon(data) == null) return;
        try {
            NativeImage image = NativeImage.read(data);
            if (image.getWidth() != 64 || image.getHeight() != 64) {
                image.close();
                return;
            }
            texture = FaviconTexture.forServer(Minecraft.getInstance().getTextureManager(), "zorza-" + ip);
            texture.upload(image);
        } catch (Exception e) {
            System.err.println("[Zorza] logo: " + e);
            clear();
        }
    }

    static void clear() {
        if (texture != null) texture.close();
        texture = null;
        bytes = null;
    }
}
