// Shared by tests/harness.groovy (the real remote commands on a local shell) and
// tests/live.groovy (a real SSH server): runs an assembled script from dist/scripts/ the way a
// Collector does, and keeps the PASS / FAILED tally. On the classpath through `groovy -cp tests`.

import org.codehaus.groovy.runtime.InvokerHelper

// The Collector's hostProps is a ParamMap: get / set, no put, not a java.util.Map.
class Props {
    private final Map values = [:]
    Props(Map initial) { values.putAll(initial) }
    def get(String key) { values[key] }
    void set(String key, value) { values[key] = value }
}

class F5TestSupport {
    final File root
    final File dist
    int failures = 0
    private final Map<String, Class> compiled = [:]

    F5TestSupport(File root) { this.root = root; dist = new File(root, 'dist') }

    void note(String name, boolean ok, String detail = '') {
        println((ok ? 'PASS    ' : 'FAILED  ') + name + (ok || !detail ? '' : '\n        ' + detail.replace('\n', '\n        ')))
        if (!ok) { failures++ }
    }

    // Run one assembled script with these resource properties. exec, when given, is bound as
    // f5TestExec (command -> [exit, out or bytes, err]) instead of an SSH session. wildvalue
    // replaces ##WILDVALUE## as the Collector does before running a collection script.
    Map run(String script, Map props, Closure exec = null, String wildvalue = null) {
        def outBytes = new ByteArrayOutputStream()
        def err = new ByteArrayOutputStream()
        def binding = new Binding()
        binding.setVariable('hostProps', new Props(props))
        def outStream = new PrintStream(outBytes, true, 'UTF-8')
        def writer = new PrintWriter(new OutputStreamWriter(outStream, 'UTF-8'), true)
        binding.setVariable('out', writer)
        if (exec != null) { binding.setVariable('f5TestExec', exec) }
        def key = script + '|' + wildvalue
        Class type = compiled.computeIfAbsent(key) {
            def text = new File(dist, 'scripts/' + script).getText('UTF-8')
            if (wildvalue != null) { text = text.replace('##WILDVALUE##', wildvalue) }
            new GroovyShell().parse(text).class
        }
        def savedErr = System.err, savedOut = System.out
        System.setErr(new PrintStream(err, true, 'UTF-8'))
        System.setOut(outStream)
        def exit
        try {
            exit = InvokerHelper.createScript(type, binding).run()
        } finally {
            writer.flush()    // print() does not auto-flush; the Collector reads all output at exit
            System.setErr(savedErr); System.setOut(savedOut)
        }
        def bytes = outBytes.toByteArray()
        def text = new String(bytes, 'UTF-8')
        [exit: exit, bytes: bytes, text: text, out: text.readLines().findAll { it.trim() }, err: err.toString('UTF-8')]
    }

    // The preamble's closures and constants, callable directly: lib().f5Selected('all').
    // Each `def name = {` closure is a local of the script, so the evaluated text ends with a
    // map of them; constants (assigned without def) are in the binding.
    Map lib(Map props = [:]) {
        def text = new File(root, 'scripts/lib/f5_common.groovy').getText('UTF-8')
        def names = (text =~ /(?m)^def ([A-Za-z_][A-Za-z0-9_]*) = \{/).collect { it[1] }
        def binding = new Binding()
        binding.setVariable('hostProps', new Props(props))
        def closures = new GroovyShell(binding).evaluate(text + '\n[' + names.collect { "${it}: ${it}" }.join(', ') + ']\n')
        binding.variables.findAll { k, v -> k ==~ /F5_[A-Z_0-9]+/ } + (closures ?: [:])
    }

    int finish() {
        println(failures ? "\n${failures} FAILED" : '\nALL PASSED')
        failures ? 1 : 0
    }
}
