import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

class CacheLoader {
    String load(Path path) {
        try {
            return Files.readString(path);
        } catch (IOException ignored) {
            return "";
        }
    }
}
