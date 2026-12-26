package com.testthispuppy;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class WebNativeDebugAdaptersTest {
    @TempDir Path root;
    private static ObjectNode waitFor(WebDebugSession debug,String status,int line)throws Exception {
        long until=System.nanoTime()+Duration.ofSeconds(30).toNanos();
        ObjectNode current;
        do{
            current=debug.state();
            if(status.equals(current.path("status").asText())&&(line==0||line==current.path("line").asInt()))return current;
            if(java.util.Set.of("error","finished","stopped").contains(current.path("status").asText()))
                fail("Expected "+status+"/"+line+" got "+current.toPrettyString());
            Thread.sleep(40);
        }while(System.nanoTime()<until);
        return fail("Expected "+status+"/"+line+" got "+current.toPrettyString());
    }
    private static void variable(ObjectNode state,String name,String expected){
        for(var value:state.path("variables"))
            if(name.equals(value.path("name").asText())&&expected.equals(value.path("value").asText()))return;
        fail("Missing "+name+"="+expected+" in "+state.toPrettyString());
    }
    private static boolean command(String... args){
        try{
            var p=new ProcessBuilder(args).start();return p.waitFor(5,java.util.concurrent.TimeUnit.SECONDS)&&p.exitValue()==0;
        }catch(Exception e){return false;}
    }
    @Test void pythonScriptAndLocalsStepIntoAndOver()throws Exception {
        assumeTrue(command("python","--version"),"Python unavailable");
        Path source=Files.writeString(root.resolve("cart.py"),"""
                def mul(quantity, price):
                    subtotal = quantity * price
                    return subtotal
                def main():
                    quantity = 2
                    price = 500
                    actual = mul(quantity, price)
                    assert actual == 1000
                    print(actual)
                main()
                """);
        try(var debug=new WebDebugSession()){
            debug.start(root,source,7,"script");var caller=waitFor(debug,"paused",7);
            variable(caller,"quantity","2");variable(caller,"price","500");
            debug.control("stepInto");var callee=waitFor(debug,"paused",2);variable(callee,"quantity","2");
            debug.control("stepOver");variable(waitFor(debug,"paused",3),"subtotal","1000");
            debug.control("resume");var finished=waitFor(debug,"finished",0);
            assertTrue(finished.path("output").asText().contains("1000"),finished.toPrettyString());
            assertTrue(finished.path("message").asText().contains(": 0"));
        }
    }
    @Test void pythonUnittestDiscoveryPausesInImplementation()throws Exception {
        assumeTrue(command("python","--version"),"Python unavailable");
        Path source=Files.writeString(root.resolve("cart.py"),"""
                def mul(quantity, price):
                    subtotal = quantity * price
                    return subtotal
                """);
        Files.writeString(root.resolve("test_cart.py"),"""
                import unittest
                from cart import mul
                class CartTest(unittest.TestCase):
                    def test_total(self):
                        self.assertEqual(mul(2,500),1000)
                """);
        try(var debug=new WebDebugSession()){
            debug.start(root,source,2,"test");
            variable(waitFor(debug,"paused",2),"quantity","2");
            debug.control("stepOver");variable(waitFor(debug,"paused",3),"subtotal","1000");
            debug.control("resume");var finished=waitFor(debug,"finished",0);
            assertTrue(finished.path("output").asText().contains("Ran 1 test"),finished.toPrettyString());
            assertTrue(finished.path("output").asText().contains("OK"),finished.toPrettyString());
        }
    }
    @Test void javaStandaloneMainWithJdiLocals()throws Exception {
        assumeTrue(javax.tools.ToolProvider.getSystemJavaCompiler()!=null,"Full JDK unavailable");
        Path source=Files.writeString(root.resolve("Cart.java"),"""
                public class Cart {
                    static int mul(int quantity, int price) {
                        int subtotal = quantity * price;
                        return subtotal;
                    }
                    public static void main(String[] args) {
                        int quantity = 2;
                        int price = 500;
                        int actual = mul(quantity, price);
                        if (actual != 1000) throw new AssertionError("wrong total");
                        System.out.println(actual);
                    }
                }
                """);
        try(var debug=new WebDebugSession()){
            debug.start(root,source,9,"script");
            variable(waitFor(debug,"paused",9),"quantity","2");
            debug.control("stepInto");variable(waitFor(debug,"paused",3),"price","500");
            debug.control("stepOver");variable(waitFor(debug,"paused",4),"subtotal","1000");
            debug.control("resume");var done=waitFor(debug,"finished",0);
            assertTrue(done.path("output").asText().contains("1000"),done.toPrettyString());
            assertTrue(done.path("message").asText().contains(": 0"),done.toPrettyString());
        }
        try(var debug=new WebDebugSession()){
            assertThrows(java.io.IOException.class,()->debug.start(root,source,9,"test"));
        }
    }
    @Test void nodeErasableTypesScriptPreservesSourceLineNumbers()throws Exception {
        assumeTrue(command("node","-e","if(process.features?.typescript!=='strip')process.exit(1)"),"Node type stripping unavailable");
        Path source=Files.writeString(root.resolve("cart.ts"),"""
                function mul(n: number, price: number): number {
                  const subtotal: number = n * price;
                  return subtotal;
                }
                function main() {
                  const quantity: number = 2;
                  const price: number = 500;
                  const actual: number = mul(quantity, price);
                  if (actual !== 1000) throw new Error("wrong total");
                  console.log(actual);
                }
                main();
                """);
        try(var debug=new WebDebugSession()){
            debug.start(root,source,8,"script");
            variable(waitFor(debug,"paused",8),"quantity","2");
            debug.control("stepInto");variable(waitFor(debug,"paused",2),"price","500");
            debug.control("stepOver");variable(waitFor(debug,"paused",3),"subtotal","1000");
            debug.control("resume");var finished=waitFor(debug,"finished",0);
            assertTrue(finished.path("output").asText().contains("1000"),finished.toPrettyString());
        }
        try(var debug=new WebDebugSession()){
            assertThrows(java.io.IOException.class,()->debug.start(root,source,8,"test"));
        }
    }
    @Test void unsupportedOrOutsideRootCannotLaunch()throws Exception{
        Path source=Files.writeString(root.resolve("cart.tsx"),"const x = <span/>;");
        try(var debug=new WebDebugSession()){
            assertThrows(java.io.IOException.class,()->debug.start(root,source,1,"script"));
            Path nested=Files.createDirectory(root.resolve("nested"));
            assertThrows(java.io.IOException.class,()->debug.start(nested,source,1,"script"));
        }
    }
}
