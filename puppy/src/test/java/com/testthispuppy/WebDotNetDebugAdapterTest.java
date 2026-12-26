package com.testthispuppy;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class WebDotNetDebugAdapterTest {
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
    private static void prerequisites()throws Exception {
        String cache=System.getenv("LOCALAPPDATA");
        assumeTrue(cache!=null&&Files.isRegularFile(Path.of(cache,"TestThisPuppy","tools","netcoredbg","3.2.0-1092-win64","bin","netcoredbg","netcoredbg.exe")),"Approved NetCoreDbg cache missing");
        Process process;
        try{process=new ProcessBuilder("dotnet","--list-sdks").start();}catch(Exception e){assumeTrue(false,"dotnet unavailable");return;}
        assumeTrue(process.waitFor(5,TimeUnit.SECONDS)&&process.exitValue()==0&&new String(process.getInputStream().readAllBytes()).contains("10.0."),"SDK 10 fixture prerequisite");
    }
    private static void runBuild(Path root,String... args)throws Exception {
        var builder=new ProcessBuilder(args).directory(root.toFile()).redirectErrorStream(true);
        builder.environment().put("DOTNET_CLI_TELEMETRY_OPTOUT","1");
        builder.environment().put("DOTNET_SKIP_FIRST_TIME_EXPERIENCE","1");
        var process=builder.start();
        var output=process.getInputStream().readAllBytes();
        assertTrue(process.waitFor(60,TimeUnit.SECONDS),"local fixture build timed out");
        assertEquals(0,process.exitValue(),new String(output));
    }
    private Path fixture()throws Exception {
        Files.writeString(root.resolve("Cart.csproj"),"""
                <Project Sdk="Microsoft.NET.Sdk">
                  <PropertyGroup><OutputType>Exe</OutputType><TargetFramework>net10.0</TargetFramework>
                  <DebugType>portable</DebugType><Optimize>false</Optimize><NuGetAudit>false</NuGetAudit></PropertyGroup>
                </Project>
                """);
        return Files.writeString(root.resolve("Cart.cs"),"""
                using System;
                public static class Cart {
                    static int Mul(int quantity, int price) {
                        int subtotal = quantity * price;
                        return subtotal;
                    }
                    public static int Main() {
                        int quantity = 2;
                        int price = 500;
                        int actual = Mul(quantity, price);
                        if (actual != 1000) return 1;
                        Console.WriteLine(actual);
                        return 0;
                    }
                }
                """);
    }
    @Test void netcoredbgBreakpointsStepAndActualLocalVariables()throws Exception{
        prerequisites();
        Path source=fixture(), packages=Files.createDirectory(root.resolve("offline-packages"));
        runBuild(root,"dotnet","restore","Cart.csproj","--source",packages.toString(),"--ignore-failed-sources","--nologo");
        runBuild(root,"dotnet","build","Cart.csproj","--no-restore","--configuration","Debug","--nologo");
        try(var debug=new WebDebugSession()){
            debug.start(root,source,10,"script");var caller=waitFor(debug,"paused",10);
            variable(caller,"quantity","2");variable(caller,"price","500");
            debug.control("stepInto");variable(waitFor(debug,"paused",3),"quantity","2");
            debug.control("stepOver");variable(waitFor(debug,"paused",4),"price","500");
            debug.control("stepOver");variable(waitFor(debug,"paused",5),"subtotal","1000");
            debug.control("resume");var done=waitFor(debug,"finished",0);
            assertTrue(done.path("output").asText().contains("1000"),done.toPrettyString());
            assertTrue(done.path("message").asText().contains(": 0"),done.toPrettyString());
        }
    }
    @Test void unbuiltSourceAndUnsupportedTestModeRefused()throws Exception{
        prerequisites();Path source=fixture();
        try(var debug=new WebDebugSession()){
            assertThrows(java.io.IOException.class,()->debug.start(root,source,10,"test"));
            debug.start(root,source,10,"script");var error=waitFor(debug,"error",0);
            assertTrue(error.path("message").asText().contains("Build"),error.toPrettyString());
        }
        // Windows must release the refused project immediately, not later during JUnit cleanup.
        Files.delete(source);
        Files.delete(root.resolve("Cart.csproj"));
        Files.delete(root);
        assertFalse(Files.exists(root));
    }
}
