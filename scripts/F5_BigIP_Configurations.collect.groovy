// Collection: the config file this instance names, printed exactly as it is on the BIG-IP (no
// added newline), so an unchanged file never reads as a change. Exits 2, printing nothing, on any
// failure: RetrievalTest alerts and no config is stored.
try {
    def relPath = f5PathFor('##WILDVALUE##')
    if (relPath == null) {
        System.err.println('instance ##WILDVALUE## does not name a collectable file')
        return 2
    }
    def path = F5_CONFIG_DIR + '/' + relPath
    def r = f5Exec(f5CollectCommand(relPath))
    if (r.exit != 0) {
        def said = (r.err ?: '').trim() ?: new String(r.bytes, 'UTF-8').trim()
        def hint = said.contains('No such file') ? '' : '; if the user is not on Advanced Shell: ' + F5_SHELL_HINT
        System.err.println('could not read ' + path + ' (exit ' + r.exit + '): ' + said.take(300) + hint)
        return 2
    }
    def output = new String(r.bytes, 'UTF-8')
    def content = f5AfterMarker(output)
    if (content == null) {
        System.err.println('could not read ' + path + ': ' + F5_SHELL_HINT +
            (output.trim() ? '. The shell said: ' + output.trim().take(200) : ''))
        return 2
    }
    def size = content.getBytes('UTF-8').length
    if (size == 0) {
        System.err.println(path + ' is empty; not stored')
        return 2
    }
    if (size > F5_MAX_CONFIG_BYTES) {
        System.err.println(path + ' is ' + size + ' bytes, over the 3 MiB (' + F5_MAX_CONFIG_BYTES +
            ' bytes) LogicMonitor stores per configuration; not collected')
        return 2
    }
    print(content)
    return 0
} catch (Exception e) {
    System.err.println('collection failed: ' + (e.message ?: e.class.name))
    return 2
}
