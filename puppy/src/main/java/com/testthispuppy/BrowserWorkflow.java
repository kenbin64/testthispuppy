package com.testthispuppy;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.openqa.selenium.By;
import org.openqa.selenium.OutputType;
import org.openqa.selenium.TakesScreenshot;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.chrome.ChromeDriver;
import org.openqa.selenium.chrome.ChromeOptions;
import org.openqa.selenium.support.ui.Select;
import org.openqa.selenium.support.ui.WebDriverWait;

/** A user-authored local workflow, performed with actual Selenium WebDriver.
 * No AI inference; each assertion checks the live DOM's observed state. */
final class BrowserWorkflow {
    private static final Set<String> ACTIONS = Set.of("open", "type", "select", "check", "uncheck", "click",
            "expect-text", "expect-no-text", "expect-value", "expect-checked", "expect-visible", "expect-url");
    record Step(int line, String action, String target, String value) {
        boolean assertion() { return action.startsWith("expect-"); }
    }
    record Plan(URI base, List<Step> steps, String source) {}
    private BrowserWorkflow() {}

    static Plan parse(JsonNode node) { return parse(node, true); }

    static Plan parse(JsonNode node, boolean needsSteps) {
        if (node == null || !node.isObject() || !node.path("url").isTextual() || (needsSteps && !node.path("steps").isTextual()))
            throw new IllegalArgumentException("Browser workflows require a loopback URL and a step table.");
        URI base;
        try { base = URI.create(node.path("url").asText()); }
        catch (IllegalArgumentException bad) { throw new IllegalArgumentException("Invalid browser URL."); }
        if (!local(base)) throw new IllegalArgumentException("Only explicit localhost or 127.0.0.1 HTTP(S) URLs are allowed.");
        if (!needsSteps) return new Plan(base, List.of(), "");
        String source = node.path("steps").asText();
        if (source.length() > 16000) throw new IllegalArgumentException("Browser plan is limited to 16,000 characters.");
        List<Step> steps = new ArrayList<>();
        String[] lines = source.split("\\R");
        boolean header = false;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].strip();
            if (line.isEmpty() || line.startsWith("#")) continue;
            String[] columns = line.split("\\|", -1);
            if (columns.length != 3) throw new IllegalArgumentException("Browser plan line " + (i+1) + " must have exactly three columns.");
            String action = columns[0].strip(), target = columns[1].strip(), value = columns[2].strip();
            if (!header) {
                if (!action.equals("action") || !target.equals("target") || !value.equals("value"))
                    throw new IllegalArgumentException("Browser plan must begin with action | target | value.");
                header = true; continue;
            }
            if (!ACTIONS.contains(action)) throw new IllegalArgumentException("Unsupported browser action at line " + (i+1) + ".");
            if (action.equals("open") || action.equals("expect-url")) {
                if (!target.isEmpty() && (!target.startsWith("/") || target.startsWith("//") || target.contains("\\")))
                    throw new IllegalArgumentException("Open/expect-url target must be a path on the selected local origin.");
            } else if (target.isEmpty() && !Set.of("expect-text", "expect-no-text").contains(action)) {
                throw new IllegalArgumentException("Missing selector at browser plan line " + (i+1));
            }
            if (action.equals("expect-checked") && !Set.of("true", "false").contains(value))
                throw new IllegalArgumentException("expect-checked requires true or false.");
            if (Set.of("expect-text", "expect-no-text").contains(action) && value.isEmpty())
                throw new IllegalArgumentException("Text expectations cannot be empty.");
            steps.add(new Step(i+1, action, target, value));
            if (steps.size() > 40) throw new IllegalArgumentException("Browser plan is limited to 40 steps.");
        }
        if (steps.isEmpty() || !steps.getFirst().action().equals("open") || steps.stream().noneMatch(Step::assertion))
            throw new IllegalArgumentException("Browser workflow requires an initial open step and at least one explicit assertion.");
        return new Plan(base, List.copyOf(steps), source);
    }

    static List<TestResult> run(Plan plan, Path out) throws Exception {
        Files.createDirectories(out);
        Files.writeString(out.resolve("browser-plan.txt"), plan.source());
        List<TestResult> results = new ArrayList<>();
        WebDriver driver = null;
        try {
            var options = new ChromeOptions();
            options.addArguments("--headless=new", "--window-size=1280,900", "--disable-background-networking");
            driver = new ChromeDriver(options);
            driver.manage().timeouts().pageLoadTimeout(Duration.ofSeconds(20));
            driver.manage().timeouts().scriptTimeout(Duration.ofSeconds(10));
            boolean stopped = false;
            for (Step step : plan.steps()) {
                String name = "Selenium plan line " + step.line() + ": " + step.action() + " " + step.target();
                if (stopped) { results.add(new TestResult("skip", name, true, "Not executed after an earlier failure.", 0)); continue; }
                long start = System.currentTimeMillis();
                String kind = step.assertion() ? "browser-assertion" : "browser-operation";
                try {
                    String detail = perform(driver, plan.base(), step);
                    if (!sameOrigin(plan.base(), URI.create(driver.getCurrentUrl()))) throw new IllegalStateException("Page left the selected local origin.");
                    results.add(new TestResult(kind, name, true, detail, System.currentTimeMillis()-start));
                } catch (Exception failure) {
                    stopped = true;
                    String message = String.valueOf(failure.getMessage()).lines().findFirst().orElse(failure.getClass().getSimpleName());
                    Path shot = out.resolve("browser-failure-line-" + step.line() + ".png");
                    String screenshot = "";
                    try { Files.write(shot, ((TakesScreenshot)driver).getScreenshotAs(OutputType.BYTES)); screenshot = "; screenshot: " + shot.toAbsolutePath(); }
                    catch (Exception ignored) { /* The real failure still stands. */ }
                    results.add(new TestResult(kind, name, false, message + screenshot, System.currentTimeMillis()-start));
                }
            }
        } catch (Exception unavailable) {
            results.add(new TestResult("skip", "Selenium browser unavailable", true,
                    String.valueOf(unavailable.getMessage()).lines().findFirst().orElse("Could not start ChromeDriver."), 0));
        } finally { if (driver != null) try { driver.quit(); } catch (Exception ignored) {} }
        return results;
    }

    /** Read-only DOM map. Never reads an input's current value, credentials or form payloads. */
    static List<TestResult> map(Plan plan, Path out) throws Exception {
        Files.createDirectories(out);
        WebDriver driver = null;
        long started = System.currentTimeMillis();
        try {
            var options = new ChromeOptions();
            options.addArguments("--headless=new", "--window-size=1280,900", "--disable-background-networking");
            driver = new ChromeDriver(options);
            driver.manage().timeouts().pageLoadTimeout(Duration.ofSeconds(20));
            driver.get(plan.base().toString());
            if (!sameOrigin(plan.base(), URI.create(driver.getCurrentUrl()))) throw new IllegalStateException("Page left the selected local origin.");
            var json = new com.fasterxml.jackson.databind.ObjectMapper();
            var report = json.createObjectNode().put("url", driver.getCurrentUrl()).put("mode", "read-only DOM map; no form values read or submissions");
            var controls = report.putArray("controls");
            var elements = driver.findElements(By.cssSelector("form,input,textarea,select,button,[role='button']"));
            report.put("totalControls", elements.size()).put("omitted", Math.max(0,elements.size()-200));
            for (WebElement element : elements.stream().limit(200).toList()) {
                String tag = element.getTagName();
                String id = attr(element,"id"), name = attr(element,"name");
                String selector = !id.isEmpty() && driver.findElements(By.id(id)).size()==1 ? "id="+id
                        : !name.isEmpty() && driver.findElements(By.name(name)).size()==1 ? "name="+name : "";
                var row = controls.addObject().put("tag",tag).put("id",id).put("name",name).put("type",attr(element,"type"))
                        .put("selector",selector).put("needsSelector",selector.isEmpty()).put("ariaLabel",attr(element,"aria-label"))
                        .put("required",element.getDomAttribute("required")!=null).put("enabled",element.isEnabled()).put("visible",element.isDisplayed());
                if ("form".equals(tag)) row.put("method",attr(element,"method"));
                if ("select".equals(tag)) {
                    var optionsArray=row.putArray("options");
                    for (WebElement option: element.findElements(By.tagName("option")).stream().limit(40).toList())
                        optionsArray.addObject().put("value",attr(option,"value")).put("label",option.getText());
                }
            }
            Path saved=out.resolve("browser-map.json");
            json.writerWithDefaultPrettyPrinter().writeValue(saved.toFile(),report);
            return List.of(new TestResult("browser-map","Read-only Selenium DOM map",true,
                    elements.size()+" form/control elements found; no value entries, clicks or submissions. Map: "+saved.toAbsolutePath(),System.currentTimeMillis()-started));
        } catch (Exception failure) {
            return List.of(new TestResult("skip","DOM map not completed",true,
                    String.valueOf(failure.getMessage()).lines().findFirst().orElse("Browser unavailable."),System.currentTimeMillis()-started));
        } finally { if(driver!=null) try{driver.quit();}catch(Exception ignored){} }
    }

    private static String attr(WebElement element,String name) {
        String value=element.getDomAttribute(name);
        return value==null?"":value;
    }

    private static String perform(WebDriver driver, URI base, Step step) {
        if (step.action().equals("open")) {
            URI url = step.target().isEmpty() ? base : base.resolve(step.target());
            if (!sameOrigin(base, url)) throw new IllegalArgumentException("Navigation must stay on the selected local origin.");
            driver.get(url.toString());
            return "Opened " + driver.getCurrentUrl();
        }
        if (!sameOrigin(base, URI.create(driver.getCurrentUrl()))) throw new IllegalStateException("Current page is outside the selected origin.");
        if (step.action().equals("expect-url")) {
            String expected = step.target().isEmpty() ? base.toString() : base.resolve(step.target()).toString();
            return assertObserved(driver, expected, () -> driver.getCurrentUrl());
        }
        By selector = step.target().isEmpty() ? By.tagName("body") : selector(step.target());
        var wait = new WebDriverWait(driver, Duration.ofSeconds(5));
        return switch (step.action()) {
            case "type" -> { WebElement e = wait.until(d -> d.findElement(selector)); e.clear(); e.sendKeys(step.value());
                yield assertObserved(driver, step.value(), () -> driver.findElement(selector).getDomProperty("value")); }
            case "select" -> { WebElement e = wait.until(d -> d.findElement(selector)); new Select(e).selectByValue(step.value());
                yield assertObserved(driver, step.value(), () -> driver.findElement(selector).getDomProperty("value")); }
            case "check", "uncheck" -> { WebElement e = wait.until(d -> d.findElement(selector)); boolean checked = step.action().equals("check");
                if (e.isSelected() != checked) { localAction(driver, base, e); e.click(); }
                yield assertObserved(driver, Boolean.toString(checked), () -> Boolean.toString(driver.findElement(selector).isSelected())); }
            case "click" -> { WebElement e = wait.until(d -> d.findElement(selector)); localAction(driver, base, e); e.click(); yield "Clicked selected DOM control."; }
            case "expect-value" -> assertObserved(driver, step.value(), () -> driver.findElement(selector).getDomProperty("value"));
            case "expect-checked" -> assertObserved(driver, step.value(), () -> Boolean.toString(driver.findElement(selector).isSelected()));
            case "expect-visible" -> assertObserved(driver, "true", () -> Boolean.toString(driver.findElement(selector).isDisplayed()));
            case "expect-text", "expect-no-text" -> {
                boolean want = step.action().equals("expect-text");
                String detail = assertObserved(driver, Boolean.toString(want),
                        () -> Boolean.toString(driver.findElement(selector).getText().contains(step.value())));
                yield "Expected text " + (want ? "present" : "absent") + ": " + step.value() + "; " + detail;
            }
            default -> throw new IllegalArgumentException("Unknown action");
        };
    }

    private static String assertObserved(WebDriver driver, String expected, java.util.function.Supplier<String> read) {
        var observed = new java.util.concurrent.atomic.AtomicReference<String>("<unavailable>");
        try {
            new WebDriverWait(driver, Duration.ofSeconds(5)).until(d -> {
                try { observed.set(String.valueOf(read.get())); return expected.equals(observed.get()); }
                catch (org.openqa.selenium.NoSuchElementException | org.openqa.selenium.StaleElementReferenceException retry) { return false; }
            });
        } catch (org.openqa.selenium.TimeoutException timeout) {
            throw new IllegalStateException("Expected [" + expected + "], observed [" + observed.get() + "]", timeout);
        }
        return "Expected [" + expected + "], observed [" + observed.get() + "]";
    }

    private static By selector(String selector) {
        if (selector.startsWith("id=")) return By.id(selector.substring(3));
        if (selector.startsWith("name=")) return By.name(selector.substring(5));
        return By.cssSelector(selector);
    }

    private static void localAction(WebDriver driver, URI base, WebElement control) {
        Object form = ((org.openqa.selenium.JavascriptExecutor)driver).executeScript(
                "const e=arguments[0]; return e.form && (e.type==='submit'||e.type==='image') ? (e.hasAttribute('formaction')?e.formAction:e.form.action) : null;", control);
        if (form instanceof String action && !action.isBlank() && !sameOrigin(base,base.resolve(action)))
            throw new IllegalStateException("Form submission targets an origin other than this local test app.");
        for (String property : List.of("href", "formAction")) {
            String address = control.getDomProperty(property);
            if (address != null && !address.isBlank() && !sameOrigin(base, base.resolve(address)))
                throw new IllegalStateException("Control points outside the reviewed local origin.");
        }
    }

    private static boolean local(URI uri) {
        return uri != null && Set.of("http", "https").contains(String.valueOf(uri.getScheme()))
                && Set.of("localhost", "127.0.0.1").contains(String.valueOf(uri.getHost()))
                && uri.getUserInfo() == null;
    }
    private static boolean sameOrigin(URI base, URI observed) {
        return local(observed) && base.getScheme().equals(observed.getScheme())
                && base.getHost().equals(observed.getHost()) && port(base) == port(observed);
    }
    private static int port(URI uri) { return uri.getPort() != -1 ? uri.getPort() : uri.getScheme().equals("https") ? 443 : 80; }
}
