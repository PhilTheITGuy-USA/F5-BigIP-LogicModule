// Active Discovery: one instance per selected config file found on the BIG-IP, top level and in
// each partition. Prints wildvalue##path##description per file. Exits 2, printing nothing, on
// any failure -- a failed discovery deletes nothing, while a successful one deletes the instance
// of every file it leaves out (deleteInactiveInstances), which is how a deselected file stops.
try {
    def selection = f5Selected(f5Prop('f5.configsource.files'))
    // A misspelt name would read as deselecting that file and delete its history: refuse the
    // whole list until it is clean.
    if (selection.unknown) {
        System.err.println('f5.configsource.files: not a known file: ' + selection.unknown.join(', ') +
            ' (names are case-sensitive). Known: ' + F5_FILES.keySet().join(', ') +
            ', or all. Nothing discovered, nothing deleted until the list is fixed')
        return 2
    }
    def r = f5Exec(f5DiscoveryCommand(selection.files))
    def text = new String(r.bytes, 'UTF-8')
    if (r.exit == 3 && !text.contains('@@')) {
        System.err.println(F5_CONFIG_DIR + ' does not exist on this host: not a BIG-IP tenant')
        return 2
    }
    def found = f5ParseDiscovery(text)
    // Every BIG-IP has both; without either, the answer cannot be trusted to delete anything.
    // A selected one must also be in the list: the two are tested a moment apart, and a save in
    // between must not read as the file being gone.
    def missing = F5_DEFAULT_FILES.findAll { !found.present.contains(it) ||
        (selection.files.contains(it) && !found.files.contains(it)) }
    if (missing) {
        System.err.println(missing.collect { F5_CONFIG_DIR + '/' + it }.join(' and ') +
            ' not found: every BIG-IP has it, so this answer is not trusted; nothing discovered, nothing deleted')
        return 2
    }
    def lines = []
    for (relPath in found.files) {
        def wildvalue = f5WildvalueFor(relPath)
        if (f5PathFor(wildvalue) != relPath) {
            System.err.println('skipped ' + relPath + ': a partition name may hold only A-Z a-z 0-9 . _ -')
            continue
        }
        def parts = relPath.split('/')
        def file = parts[-1]
        def description = F5_FILES[file] + (parts.size() > 1 ? ' (partition ' + parts[1] + ')' : '')
        lines << wildvalue + '##' + relPath + '##' + description
    }
    lines.each { println it }
    return 0
} catch (Exception e) {
    System.err.println('discovery failed: ' + (e.message ?: e.class.name))
    return 2
}
