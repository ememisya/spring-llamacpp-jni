import com.fasterxml.jackson.databind.ObjectMapper;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Supplies Spring transport annotations that the TypeScript generator does not emit. */
class ControllerMetadata {
    public static void main(String[] args) throws Exception {
        Path classes = Path.of(args[0]);
        String packageName = args[1];
        var endpoints = new TreeMap<String, Endpoint>();
        try (var files = Files.list(classes.resolve(packageName.replace('.', '/')))) {
            for (Path file : files.filter(path -> path.toString().endsWith(".class")).sorted().toList()) {
                String name = file.getFileName().toString().replaceFirst("\\.class$", "");
                Class<?> controller = Class.forName(packageName + "." + name, false,
                        ControllerMetadata.class.getClassLoader());
                if (controller.isAnnotationPresent(RestController.class)) {
                    collectEndpoints(controller, endpoints);
                }
            }
        }
        new ObjectMapper().writeValue(Path.of(args[2]).toFile(), endpoints);
    }

    private static void collectEndpoints(Class<?> controller, Map<String, Endpoint> endpoints) {
        RequestMapping resource = AnnotatedElementUtils.findMergedAnnotation(controller, RequestMapping.class);
        for (Method method : controller.getDeclaredMethods()) {
            RequestMapping route = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class);
            if (route == null) {
                continue;
            }
            var headers = new LinkedHashMap<String, String>();
            for (var parameter : method.getParameters()) {
                RequestHeader header = parameter.getAnnotation(RequestHeader.class);
                if (header != null) {
                    String name = header.name().isEmpty() ? header.value() : header.name();
                    headers.put(parameter.getName(), name.isEmpty() ? parameter.getName() : name);
                }
            }
            List<String> consumes = mediaTypes(route.consumes(), resource == null ? new String[0] : resource.consumes());
            List<String> produces = mediaTypes(route.produces(), resource == null ? new String[0] : resource.produces());
            String name = controller.getSimpleName() + "." + method.getName();
            if (endpoints.put(name, new Endpoint(headers, consumes, produces)) != null) {
                throw new IllegalStateException("Give overloaded controller methods distinct names: " + name);
            }
        }
    }

    private static List<String> mediaTypes(String[] method, String[] resource) {
        return Arrays.asList(method.length == 0 ? resource : method);
    }

    record Endpoint(Map<String, String> headers, List<String> consumes, List<String> produces) { }
}
