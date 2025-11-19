/*
Copyright © 2014-2018 European Support Limited

Licensed under the Apache License, Version 2.0 (the "License")
you may not use this file except in compliance with the License.
You may obtain a copy of the License at

http://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing, software
distributed under the License is distributed on an "AS IS" BASIS,
WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
See the License for the specific language governing permissions and
limitations under the License.
*/

package com.amdocs.ginger;

import java.awt.Toolkit;
import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.StringSelection;
import java.io.File;
import java.io.IOException;
import java.lang.instrument.Instrumentation;
import java.lang.management.ManagementFactory;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import javax.swing.JFrame;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;

public class GingerAgent {

    public static final String GINGER_JAVA_AGENT_VERSION = "2024.1.0.0";

    private static Thread t1 = null;
    private static Instrumentation mInstrumentation = null;
    static GingerJavaSocketServer srv;
    static GingerAgentFrame GAF = null;
    private static boolean bDone = false;

    public static int SOCKET_ACCEPT_PORT = 8888;
    public static boolean SHOW_AGENT = true;
    public static String TESTED_APPLICATION_PID;
    private static Instrumentation instrumentation;

    // Main is called when launching as standalone jar
    public static void main(String[] args) {
        validateFolderName();
        if (args.length > 0) {
            String AgentArgs = "";
            String PID = "";
            String GingerJarPath = "";

            for (String s : args) {
                // pulling the args needed for the attaching GingerAgent
                if (s.startsWith("PID=")) {
                    String[] a = s.split("=", 2);
                    PID = a[1];
                } else if (s.startsWith("AgentJarPath=")) {
                    String[] a = s.split("=", 2);
                    GingerJarPath = a[1];
                    continue; // no need to add to AgentArgs
                }

                // Pass the args to GingerAgent load (PID and other will be used for info on console)
                if (AgentArgs.length() > 0) AgentArgs += ",";
                AgentArgs += s;
            }

            if (GingerJarPath.length() == 0) {
                GingerJarPath = GetJarPath();
            }

            if (PID.length() > 0) {
                Attach(GingerJarPath, AgentArgs, PID);
            } else {
                JOptionPane.showMessageDialog(null, "Please specify PID");
            }
        } else {
            GingerAgentStarterFrame frame = new GingerAgentStarterFrame();
            frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
            frame.setTitle("Ginger Starter");
            frame.pack();
            frame.setVisible(true);
        }
    }

    private static void ParseArgs(String args) {
        if (args != null && args.length() > 0) {
            String params[] = args.split(",");

            // TODO: use continue and err if param not recognized
            for (String ParamVal : params) {
                SetParamVal(ParamVal);
            }
        }
    }

    private static void SetParamVal(String paramVal) {
        String aParVal[] = paramVal.split("=", 2);

        // TODO: add check that there are param=val pair
        if (aParVal.length < 2) return;

        String Param = aParVal[0];
        String Val = aParVal[1];

        if ("ShowGingerAgentConsole".equals(Param)) {
            SHOW_AGENT = Boolean.parseBoolean(Val);
        } else if ("Port".equals(Param)) {
            SOCKET_ACCEPT_PORT = Integer.parseInt(Val);
        } else if ("PID".equals(Param)) {
            TESTED_APPLICATION_PID = Val;
        } else {
        }
    }

    // Attach the GingerAgent to a running JVM process based on process ID (JDK 9+ / JDK 25 compatible)
    public static void Attach(String gingerAgentJar, String agentArgs, String pid) {
        if (!validateFolderName()) {
            System.exit(0);
            return;
        }

        try {
            ensureAttachApiPresent();

            // Load VirtualMachine via reflection to avoid compile-time dependency and to work with modular JDKs
            ClassLoader cl = ClassLoader.getSystemClassLoader();
            Class<?> vmClass = Class.forName("com.sun.tools.attach.VirtualMachine", false, cl);

            Method attach = vmClass.getMethod("attach", String.class);
            Object vm = attach.invoke(null, pid);

            try {
                Method loadAgent = vmClass.getMethod("loadAgent", String.class, String.class);
                loadAgent.invoke(vm, gingerAgentJar, agentArgs);
            } finally {
                Method detach = vmClass.getMethod("detach");
                detach.invoke(vm);
            }

        } catch (InvocationTargetException ite) {
            // Unwrap exceptions thrown by reflective calls
            Throwable cause = ite.getCause();
            if (cause != null) {
                System.err.println("Attach API call failed: " + cause.getClass().getName() + ": " + cause.getMessage());
                cause.printStackTrace();
            } else {
                ite.printStackTrace();
            }
        } catch (Exception t) {
            // Provide helpful diagnostics for modular runtimes
            System.err.println("Failed to attach and load agent. Reason: " + t.getClass().getName() + " - " + t.getMessage());
            t.printStackTrace();
            if (t instanceof ClassNotFoundException) {
                System.err.println("Attach API not found on the current runtime. On JDK 9+ the attach API lives in the 'jdk.attach' module.");
                System.err.println("Run with a full JDK or enable the module, for example:");
                System.err.println("  java --add-modules jdk.attach -jar GingerAgentLauncher.jar");
                System.err.println("Or run using a JDK (not a JRE) whose jdk.attach module is available.");
            }
        }
    }

    /**
     * Ensures com.sun.tools.attach.VirtualMachine is loadable.
     * For JDK 9+ (including JDK 25) the Attach API is provided by the jdk.attach module.
     * If the class is not found we provide a clear message and fail.
     */
    private static void ensureAttachApiPresent() throws Exception {
        if (isAttachApiAvailable()) {
            return;
        }

        // On modern JDKs we can't simply add modules programmatically in a supported way.
        // Provide helpful guidance to user and fail-fast.
        throw new IllegalStateException(
                "Attach API (com.sun.tools.attach.VirtualMachine) not available on this runtime.\n" +
                        "On JDK 9+ the Attach API is provided by the 'jdk.attach' module.\n" +
                        "Please run with a full JDK where the 'jdk.attach' module is present, or start the JVM with:\n" +
                        "    --add-modules jdk.attach\n" +
                        "and ensure you are not using a stripped-down JRE.\n"
        );
    }

    private static boolean isAttachApiAvailable() {
        try {
            Class.forName("com.sun.tools.attach.VirtualMachine", false, ClassLoader.getSystemClassLoader());
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    // The old tools.jar lookup is not relevant on JDK 9+. We keep the helper only for legacy contexts (unused here).
    private static File findToolsJar() {
        // not used for modern JDKs; kept for compatibility if you run on very old JDKs.
        return null;
    }

    public static String getFolderName(String directoryName) {
        File directory = new File(directoryName);
        //get all the files from a directory
        String rName = null;
        File[] fList = directory.listFiles();
        if (fList == null) return null;
        for (File file : fList) {
            if (file.getName().contains("hsperfdata_")) {
                rName = file.getName().toString();
            }
        }
        return rName;
    }

    private static boolean validateFolderName() {
        String folder = null;
        String hsperfdata = System.getProperty("java.io.tmpdir");
        String JavaFolderName = getFolderName(hsperfdata);
        String user = System.getProperty("user.name");

        String expectedFolderName = "hsperfdata_" + user;

        if (JavaFolderName == null || !expectedFolderName.equals(JavaFolderName)) {

            String Message = "Attach cannot be done!\n For allowing successful attach to process please do the following:\n\n" +
                    "1. Close all running Java Applications\n" +
                    "2. Go to C:\\Users\\" + user + "\\AppData\\Local\\Temp\n" +
                    "3. Find folder name '" + JavaFolderName + "'" + "\n" +
                    "4. Rename the folder name from: " + JavaFolderName + " To: " + expectedFolderName + "\n" +
                    "5. restart all Java processes and try to attach the GingerAgent again\n\n" +
                    "Click 'Yes' to copy these instructions to Clipboard";

            int input = JOptionPane.showOptionDialog(null, Message, "Java Folder are not Set", JOptionPane.OK_OPTION, JOptionPane.INFORMATION_MESSAGE, null, null, null);

            if (input == JOptionPane.OK_OPTION) {
                StringSelection stringSelection = new StringSelection(Message);
                Clipboard clpbrd = Toolkit.getDefaultToolkit().getSystemClipboard();
                clpbrd.setContents(stringSelection, null);
            }

            return false;
        }
        return true;
    }

    // agentmain is called after the GingerAgent is attached to the JVM
    public static void agentmain(String args, Instrumentation inst) {
        ParseArgs(args);
        instrumentation = inst;
        StartGingerAgent();
    }

    // premain is called when GingerAgent is part of the app launch using -javaagent
    public static void premain(String args, Instrumentation inst) {
        ParseArgs(args);
        instrumentation = inst;
        StartGingerAgent();
    }

    private static void StartGingerAgent() {

        // use for wait for idle
        try {

            // Define task to be executed on the EDT (Swing)
            Runnable task = new Runnable() {

                public void run() {

                    if (SHOW_AGENT) ShowAgent();
                    StartServer();

                    // use later for instrumentation
//	        		 ClassLogger transformer = new ClassLogger();
//		     	     instrumentation.addTransformer(transformer, true);
//
                }
            };

            // Schedule on EDT using supported API instead of internal sun.* classes
            SwingUtilities.invokeLater(task);

        } catch (Exception ex) {
            ex.printStackTrace();
        }
    }

    public static void WriteLog(String TXT) {
        System.out.println(TXT);
    }

    public static void StartServer() {

        bDone = true;

        t1 = new Thread(new Runnable() {
            public void run() {
                try {
                    if (SHOW_AGENT) {
                        WriteLog("Ginger Agent Started");
                        WriteLog("---------------------------------");
                        WriteLog("Process ID of Attached Application = " + TESTED_APPLICATION_PID);
                        WriteLog("Port = " + SOCKET_ACCEPT_PORT);
                        WriteLog("JAVA_HOME: " + System.getenv("JAVA_HOME"));
                        WriteLog("JAVA_HOME: " + System.getenv("JAVA_HOME"));
                        WriteLog("Package Version: " + Runtime.class.getPackage().getImplementationVersion());
                        WriteLog("java.version: " + System.getProperty("java.version"));
                        WriteLog("ManagementFactory Version: " + ManagementFactory.getRuntimeMXBean().getSpecVersion());
                        WriteLog("Ginger GINGER_JAVA_AGENT_VERSION: " + GINGER_JAVA_AGENT_VERSION);
                        WriteLog("---------------------------------");
                    }

                    WriteLog("Ginger: Starting Socket Server");
                    srv = new GingerJavaSocketServer(SOCKET_ACCEPT_PORT);
                    srv.listen();

                    WriteLog("==============================================================");
                    WriteLog("Ginger: srv.listen() done = Socket is Closed !");
                    WriteLog("==============================================================");

                } catch (Exception e) {
                    WriteLog("GingerAgent ERROR: " + e.getMessage());
                    // TODO Auto-generated catch block
                    e.printStackTrace();
                }
            }
        });
        t1.start();
    }

    static void ShowAgent() {
        try {
            WriteLog("Show Ginger Agent Console");
            GAF = new GingerAgentFrame();
            GAF.setVisible(true);
        } catch (Exception e) {
        }
    }


    public static String GetJarPath() {
        String GingerJarPath = "";
        try {
            GingerJarPath = new File(".").getCanonicalPath();
            GingerJarPath = GingerJarPath + File.separator + "GingerAgent.jar";
            // TODO: mark it red + message
        } catch (Exception e) {
            // TODO Auto-generated catch block
            e.printStackTrace();
        }

        return GingerJarPath;
    }

    public static void setStatus(String txt) {
        if (GAF != null) {
            GAF.setStatus(txt);
        }
    }
}
