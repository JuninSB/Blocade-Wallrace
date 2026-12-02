const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const cp = require('node:child_process');

if (process.argv.length !== 5) {
    console.error('Usage: node test-bridge.cjs JAVA_HOME JSON_JAR LINUX_SESSION_BINARY');
    process.exit(2);
}
const [, , javaHome, jsonJar, session] = process.argv;
const temp = fs.mkdtempSync(path.join(os.tmpdir(), 'wallrace-bridge-'));
const root = path.join(__dirname, '..');
function write(name, content) {
    const target = path.join(temp, name);
    fs.mkdirSync(path.dirname(target), { recursive: true });
    fs.writeFileSync(target, content);
    return target;
}
function run(command, args) { return cp.execFileSync(command, args, { stdio: 'inherit' }); }
function isolated(name, source) {
    return write(name, fs.readFileSync(source, 'utf8').replaceAll('37461', '37462'));
}
try {
    const sources = [
        write('android/content/Context.java', 'package android.content; import android.content.pm.ApplicationInfo; public class Context { public Context getApplicationContext(){return this;} public ApplicationInfo getApplicationInfo(){return new ApplicationInfo();} public java.io.File getFilesDir(){return new java.io.File(System.getProperty("wallrace.nativeDir"));}}'),
        write('android/content/pm/ApplicationInfo.java', 'package android.content.pm; public class ApplicationInfo {public String nativeLibraryDir=System.getProperty("wallrace.nativeDir");}'),
        write('android/os/Looper.java', 'package android.os; public class Looper {public static Looper getMainLooper(){return new Looper();}}'),
        write('android/os/Handler.java', 'package android.os; public class Handler {public Handler(Looper l){} public boolean post(Runnable r){r.run();return true;} public boolean postDelayed(Runnable r,long ms){return true;} public void removeCallbacks(Runnable r){}}'),
        write('android/util/Log.java', 'package android.util; public class Log {public static int w(String t,String m,Throwable e){System.err.println(m+": "+e);return 0;}}'),
        isolated('org/wallrace/lab/WallraceBridge.java', path.join(root, 'WallraceBridge.java')),
        ...['BridgeTest.java', 'WallTest.java', 'InvalidTest.java', 'ProfileTest.java', 'HistoryTest.java', 'PonderTest.java', 'PonderWallTest.java', 'MatchRecordTest.java'].map(name =>
            isolated('org/wallrace/lab/' + name, path.join(__dirname, name))),
    ];
    run(path.join(javaHome, 'bin', 'javac'), ['-cp', jsonJar, '-d', temp, ...sources]);
    const lib = path.join(temp, 'libwallrace-session.so');
    fs.symlinkSync(path.resolve(session), lib);
    const java = path.join(javaHome, 'bin', 'java');
    const base = ['-Dwallrace.nativeDir=' + temp, '-cp', temp + path.delimiter + jsonJar];
    run(java, [...base, 'org.wallrace.lab.BridgeTest']);
    run(java, [...base, 'org.wallrace.lab.MatchRecordTest']);
    fs.unlinkSync(lib);
    const fake = write('fake-engine', '#!/bin/sh\nread -r snapshot\nread -r suggestion\nprintf "ok\\t1\\t0\\t-1\\t10\\t10\\t-\\t0\\tboard\\n"\nprintf "ok\\t1\\t0\\t-1\\t10\\t10\\tb8h\\t6\\tboard\\n"\n');
    fs.chmodSync(fake, 0o700);
    fs.symlinkSync(fake, lib);
    run(java, [...base, 'org.wallrace.lab.WallTest']);
    fs.unlinkSync(lib);
    const profileEngine = write('profile-engine', '#!/bin/sh\nread -r snapshot\nread -r suggestion\nprintf "%s\\n" "$suggestion" >> "' + temp + '/requests"\nsleep 1\nprintf "ok\\t1\\t0\\t-1\\t10\\t10\\t-\\t0\\tboard\\n"\nprintf "ok\\t1\\t0\\t-1\\t10\\t10\\tb8h\\t6\\tboard\\n"\n');
    fs.chmodSync(profileEngine, 0o700);
    fs.symlinkSync(profileEngine, lib);
    run(java, [...base, 'org.wallrace.lab.ProfileTest']);
    fs.unlinkSync(lib);
    const historyEngine = write('history-engine', '#!/bin/sh\nread -r snapshot\nread -r suggestion\nprintf "%s\\n" "$suggestion" >> "' + temp + '/history-requests"\nprintf "ok\\t1\\t0\\t-1\\t10\\t10\\t-\\t0\\tboard\\n"\nprintf "ok\\t1\\t0\\t-1\\t10\\t10\\te2\\t2\\tboard\\n"\n');
    fs.chmodSync(historyEngine, 0o700);
    fs.symlinkSync(historyEngine, lib);
    run(java, [...base, 'org.wallrace.lab.HistoryTest']);
    fs.unlinkSync(lib);
    const ponderEngine = write('ponder-engine', '#!/bin/sh\nread -r snapshot\nread -r suggestion\nprintf "start\\n" >> "' + temp + '/ponder-requests"\nprintf "ok\\t1\\t1\\t-1\\t10\\t10\\t-\\t0\\tboard\\n"\ncase "$snapshot" in\n"snapshot 1 "*) printf "ok\\t1\\t1\\t-1\\t10\\t10\\te8\\t3\\tboard\\n"; read -r move; printf "ok\\t2\\t0\\t-1\\t10\\t10\\te8\\t0\\tboard\\n"; read -r ponder; printf "info\\t2\\t0\\t-1\\t10\\t10\\te2\\t2\\tboard\\n"; printf "ready\\n" >> "' + temp + '/ponder-requests"; sleep 0.2; printf "info\\t2\\t0\\t-1\\t10\\t10\\td1\\t3\\tboard\\n"; sleep 1 ;;\n*) printf "ok\\t1\\t0\\t-1\\t10\\t10\\te2\\t2\\tboard\\n" ;;\nesac\n');
    fs.chmodSync(ponderEngine, 0o700);
    fs.symlinkSync(ponderEngine, lib);
    run(java, [...base, 'org.wallrace.lab.PonderTest']);
    fs.unlinkSync(lib);
    const wallPonder = write('wall-ponder-engine', '#!/bin/sh\nread -r snapshot\nread -r suggestion\nprintf "ok\\t1\\t1\\t-1\\t10\\t10\\t-\\t0\\tboard\\n"\nprintf "ok\\t1\\t1\\t-1\\t10\\t10\\tb8h\\t2\\tboard\\n"\nread -r move\nprintf "ok\\t2\\t0\\t-1\\t10\\t9\\tb8h\\t0\\tboard\\n"\nread -r ponder\nprintf "info\\t2\\t0\\t-1\\t10\\t9\\te2\\t3\\tboard\\n"\nprintf "ok\\t2\\t0\\t-1\\t10\\t9\\te2\\t3\\tboard\\n"\n');
    fs.chmodSync(wallPonder, 0o700);
    fs.symlinkSync(wallPonder, lib);
    run(java, [...base, 'org.wallrace.lab.PonderWallTest']);
    fs.unlinkSync(lib);
    const invalid = write('invalid-engine', '#!/bin/sh\nread -r snapshot\nread -r suggestion\nprintf "invalid\\t0\\t0\\t-1\\t10\\t10\\t-\\t0\\tboard\\n"\nprintf "stale\\t0\\t0\\t-1\\t10\\t10\\t-\\t0\\tboard\\n"\n');
    fs.chmodSync(invalid, 0o700);
    fs.symlinkSync(invalid, lib);
    run(java, [...base, 'org.wallrace.lab.InvalidTest']);
} finally {
    fs.rmSync(temp, { recursive: true, force: true });
}
