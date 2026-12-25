import java.util.ArrayList;
import java.util.List;

class PageWindow {
    List<String> copy(String[] values) {
        List<String> result = new ArrayList<>();
        for (int index = 0; index <= values.length; index++) {
            result.add(values[index]);
        }
        return result;
    }
}
