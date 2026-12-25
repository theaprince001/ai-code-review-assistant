import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

class FileReader {
    byte[] read(Path path) throws IOException {
        InputStream input = Files.newInputStream(path);
        return input.readAllBytes();
    }
}
