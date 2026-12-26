import com.sun.jdi.*;
import com.sun.jdi.connect.*;
import com.sun.jdi.event.*;
import com.sun.jdi.request.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import javax.tools.ToolProvider;

/** Real JDI adapter for a reviewed standalone Java source, using the same line JSON protocol. */
class JavaDebuggerAdapter {
    private Path source;
    private int line;
    private String status="starting", message="Preparing Java debugger", output="";
    private List<String[]> variables=List.of();
    private Process target;
    private final BlockingQueue<String> commands=new LinkedBlockingQueue<>();
    private volatile boolean stop, timedOut;
    private boolean hit;
    private ScheduledExecutorService watchdog;

    private static String quote(String text) {
        StringBuilder b=new StringBuilder("\"");
        for(int i=0;i<text.length();i++){
            char c=text.charAt(i);
            switch(c){
                case '\\' -> b.append("\\\\"); case '"' -> b.append("\\\"");
                case '\n' -> b.append("\\n"); case '\r' -> b.append("\\r"); case '\t' -> b.append("\\t");
                default -> {if(c<32)b.append(String.format("\\u%04x",(int)c));else b.append(c);}
            }
        }
        return b.append('"').toString();
    }
    private synchronized void emit(String next,String detail){
        if(next!=null)status=next;if(detail!=null)message=detail;
        StringJoiner vars=new StringJoiner(",","[","]");
        for(String[] v:variables)vars.add("{\"name\":"+quote(v[0])+",\"value\":"+quote(v[1])+"}");
        System.out.println("{\"status\":"+quote(status)+",\"source\":"+quote(String.valueOf(source))
                +",\"line\":"+line+",\"column\":0,\"variables\":"+vars
                +",\"output\":"+quote(output)+",\"message\":"+quote(message)+"}");
        System.out.flush();
    }
    private synchronized void addOutput(String text){
        output+=text;
        if(output.length()>32000)output=output.substring(output.length()-32000);
        emit(null,null);
    }
    private void readCommands(){
        Thread.ofVirtual().start(()->{
            try(var in=new BufferedReader(new InputStreamReader(System.in))){
                String action;
                while((action=in.readLine())!=null){
                    if(action.equals("stop")){stop=true;if(target!=null)target.destroyForcibly();}
                    commands.offer(action);
                }
            }catch(IOException ignored){}
        });
    }
    private Thread capture(InputStream stream){
        return Thread.ofVirtual().start(()->{
            try(var in=new BufferedReader(new InputStreamReader(stream))){
                String text;while((text=in.readLine())!=null)addOutput(text+"\n");
            }catch(IOException ignored){}
        });
    }
    private void compile(Path source,Path classes)throws IOException {
        var compiler=ToolProvider.getSystemJavaCompiler();
        if(compiler==null)throw new IOException("A full JDK is required for Java debugging");
        ByteArrayOutputStream diagnostics=new ByteArrayOutputStream();
        int exit=compiler.run(null,diagnostics,diagnostics,"-g","-proc:none","-implicit:none",
                "-classpath",classes.toString(),"-sourcepath",classes.toString(),"-d",classes.toString(),source.toString());
        if(diagnostics.size()>0)addOutput(diagnostics.toString(java.nio.charset.StandardCharsets.UTF_8));
        if(exit!=0)throw new IOException("Standalone Java compilation failed. Choose a self-contained source with a main method.");
    }
    private static String mainClass(Path source,Path classes)throws IOException {
        String basename=source.getFileName().toString().replaceFirst("\\.java$","");
        try(var files=Files.walk(classes)){
            var matches=files.filter(p->p.getFileName().toString().equals(basename+".class")).toList();
            if(matches.size()!=1)throw new IOException("Could not identify the compiled main class");
            String relative=classes.relativize(matches.getFirst()).toString().replace(File.separatorChar,'.');
            return relative.substring(0,relative.length()-6);
        }
    }
    private static String primitive(Value v){
        if(v==null)return "null";
        if(v instanceof StringReference s){String text=s.value();return text.substring(0,Math.min(300,text.length()));}
        if(v instanceof PrimitiveValue)return v.toString();
        return null;
    }
    private void pause(LocatableEvent event,EventRequestManager manager,String klass)throws Exception {
        if(event instanceof StepEvent)manager.deleteEventRequest(event.request());
        line=event.location().lineNumber(); hit=true;
        StackFrame frame=event.thread().frame(0);
        List<String[]> locals=new ArrayList<>();
        try{
            for(LocalVariable var:frame.visibleVariables()){
                String value=primitive(frame.getValue(var));
                if(value!=null)locals.add(new String[]{var.name(),value});
                if(locals.size()>=100)break;
            }
        }catch(AbsentInformationException ignored){}
        variables=locals;emit("paused","Paused at "+source+":"+line);
        String action=commands.poll(300,TimeUnit.SECONDS);
        variables=List.of();
        if(action==null||stop||action.equals("stop")){
            stop=true;target.destroyForcibly();return;
        }
        if(action.equals("stepInto")||action.equals("stepOver")){
            var request=manager.createStepRequest(event.thread(),StepRequest.STEP_LINE,
                    action.equals("stepInto")?StepRequest.STEP_INTO:StepRequest.STEP_OVER);
            request.addClassFilter(klass+"*");request.addCountFilter(1);request.enable();
        }else if(!action.equals("resume"))throw new IOException("Unknown debugger action");
        emit("running","Running");
    }
    private void run(String[] args)throws Exception {
        Path root=Path.of(args[0]).toRealPath();
        source=Path.of(args[1]).toRealPath();line=Integer.parseInt(args[2]);
        if(!Files.isDirectory(root)||!Files.isRegularFile(source)||!source.startsWith(root)
                ||!source.getFileName().toString().endsWith(".java")||line<1||line>1000000
                ||!args[3].equals("script"))throw new IOException("Java debugger currently supports a trusted standalone source main, not project tests");
        readCommands();
        watchdog=Executors.newSingleThreadScheduledExecutor(r->{Thread t=new Thread(r);t.setDaemon(true);return t;});
        watchdog.schedule(()->{timedOut=true;stop=true;commands.offer("stop");if(target!=null)target.destroyForcibly();},300,TimeUnit.SECONDS);
        Path classes=Files.createTempDirectory("ttp-java-debug-");
        VirtualMachine vm=null;
        try{
            emit("running","Compiling standalone Java source");compile(source,classes);
            if(stop)return;
            String klass=mainClass(source,classes);
            var connector=Bootstrap.virtualMachineManager().defaultConnector();
            var launch=connector.defaultArguments();
            launch.get("main").setValue(klass);launch.get("options").setValue("-cp \""+classes+"\"");
            launch.get("suspend").setValue("true");
            vm=connector.launch(launch);target=vm.process();
            Thread stdout=capture(target.getInputStream()),stderr=capture(target.getErrorStream());
            var manager=vm.eventRequestManager();
            ClassPrepareRequest prepare=manager.createClassPrepareRequest();prepare.addClassFilter(klass+"*");prepare.enable();
            int breakpointLine=line;boolean done=false;vm.resume();emit("running","Running to breakpoint");
            while(!stop&&!done){
                EventSet events=vm.eventQueue().remove(1000);
                if(events==null)continue;
                for(Event event:events){
                    if(event instanceof ClassPrepareEvent cp){
                        try{for(Location location:cp.referenceType().locationsOfLine(breakpointLine)){
                            if(!location.sourceName().equals(source.getFileName().toString()))continue;
                            manager.createBreakpointRequest(location).enable();
                        }}catch(AbsentInformationException ignored){}
                    }else if(event instanceof BreakpointEvent bp)pause(bp,manager,klass);
                    else if(event instanceof StepEvent step)pause(step,manager,klass);
                    else if(event instanceof VMDeathEvent||event instanceof VMDisconnectEvent)done=true;
                }
                if(!stop&&!done)events.resume();
            }
            if(stop)target.destroyForcibly();
            if(!target.waitFor(10,TimeUnit.SECONDS)){target.destroyForcibly();throw new IOException("Java debugger target did not exit");}
            stdout.join(1000);stderr.join(1000);
            if(timedOut)emit("error","Debugger session exceeded five minutes");
            else if(stop)emit("stopped","Stopped by developer");
            else emit("finished","Java exited: "+target.exitValue()+(hit?"":"; no breakpoint hit"));
        } finally {
            if(vm!=null)try{vm.dispose();}catch(VMDisconnectedException ignored){}
            if(target!=null&&target.isAlive())target.destroyForcibly();
            watchdog.shutdownNow();
            // Only the just-created private compilation directory, never source/project files.
            try(var paths=Files.walk(classes)){for(Path item:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(item);}
        }
    }
    public static void main(String[] args){
        var adapter=new JavaDebuggerAdapter();
        try{adapter.run(args);}catch(Exception error){adapter.emit(adapter.stop?"stopped":"error",String.valueOf(error.getMessage()));}
    }
}
