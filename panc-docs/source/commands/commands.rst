
panc
====

Name
----

panc -- compile pan language templates

Synopsis
--------

panc
[``--no-debug`` \| ``--debug``]
[``--debug-ns-include regex``]
[``--debug-ns-exclude regex``]
[``--initial-data dict-dml``]
[``--include-path path``]
[``--output-dir dir``]
[``--formats formats``]
[``--java-opts java-options``]
[``--max-iteration limit``]
[``--max-recursion limit``]
[``--nthread number``]
[``--no-disable-escaping`` \| ``--disable-escaping``]
[``--logging string``]
[``--log-file file``]
[``--warnings flag``]
[``-v`` \| ``--no-verbose`` \| ``--verbose``]
[``-h`` \| ``--no-help`` \| ``--help``]
[``--version``]
[template ...]

Description
-----------

The ``panc`` command will compile a collection of pan language templates
into a set of machine configuration files. This command, with its
reorganized and simplified options, replaces the older ``panc`` command.

``--no-debug, --debug``
    Enable or disable all debugging. By default, debugging is turned
    off.

``--debug-ns-include=``
    Define a pattern to selectively enable the pan ``debug`` and
    ``traceback`` functions. Those functions will be enabled for
    templates where the template name matches one of the include regular
    expressions *and* does not match an exclude regular expression. This
    option may appear multiple times.

``--debug-ns-exclude=``
    Define a pattern to selectively disable the pan ``debug`` and
    ``traceback`` functions. Those functions will be disabled for
    templates where the template name matches one of the exclude regular
    expressions. This option may appear multiple times. Exclusion takes
    precedence over inclusion.

``--initial-data=``
    A DML expression that evaluates to an dict. This value will be used
    as the starting dict for all object templates. This is a convenient
    mechanism for injecting build numbers and other metadata in the
    profiles.

``--include-path=``
    Defines the source directories to search when looking for templates.
    The value must be a list of absolute directories delimited by the
    platform's path separator. If this is not specified, the current
    working directory is used.

``--output-dir=``
    Set where the machine configuration files will be written. If this
    option is not specified, then the current working directory is used
    by default.

``--formats=``
    A comma separated list of desired output formats. Allowed values are
    "pan", "pan.gz", "xml", "xml.gz", "json", "json.gz", "txt", "dep", "dep.gz",
    "depx", "depx.gz" and "dot".
    The default value is "pan,dep". See
    :ref:`depx-output` for the extended dependency trace.

``--java-opts=``
    List of options to use when starting the java virtual machine. These
    are passed directly to the ``java`` command and must be valid.
    Multiple options can be specified by separating them with a space.
    When using multiple options, the full value must be enclosed in
    quotes.

``--max-iteration=``
    Set the limit on the maximum number of permitted loop iterations.
    This is used to avoid infinite loops. The default value is 5000.

``--max-recursion=``
    Set the limit on the maximum number of permitted recursions. The
    default value is 10.

``--nthread=``
    The number of threads to use for profile processing. The default
    value of zero will use a number equal to the number of CPU cores on
    the machine.

``--no-disable-escaping, --disable-escaping``
    Enable or disable the escaping of path elements. The default value
    is to enable the escaping of path elements.

``--logging=``
    Enable compiler logging; possible values are "all", "none",
    "include", "call", "task", and "memory". A log file must be
    specified with the ``--log-file`` option to capture the logging
    information.

``--log-file=``
    Set the name of the file to use to store logging information.

``--warnings=``
    Possible values are "on", "off", and "fatal". The last value will
    turn all warnings into fatal errors.

``-v, --no-verbose, --verbose``
    At the end of a compilation, print run statistics including the
    numbers of files processed, total time, and memory used. The default
    is not to print these values.

``-h, --no-help, --help``
    Print a short summary of command usage if requested. No other
    processing is done if this option is given.

``--version``
    Prints pan compiler version.

The ``panc`` command is just a wrapper script around the ``java``
command to simplify setting various options. The typical case is that
the command is invoked without options and just a list of object
templates as the arguments. Larger sets of templates will need to set
the memory option for the Java Virtual Machine; this should be done
through the ``--java-opts`` option.


.. _depx-output:

Extended dependency traces (depx)
=================================

Select ``depx`` to write a ``.depx`` file containing runtime include/create
activity and the complete file dependency set. With global-variable tracing
enabled, it also contains selected variable operations and typed values (see
:ref:`global_variable_tracing_contract`). For example::

    panc --formats pan,depx profiles/example.pan

Select ``depx.gz`` for a gzip-compressed ``.depx.gz`` file with the same
UTF-8 content, streamed directly without an intermediate uncompressed file::

    panc --formats pan,depx.gz profiles/example.pan

The existing ``dep`` output and default formats are unchanged.
Collection is enabled only when a selected
formatter requests it. Within each profile, metadata shares existing template
and source-location references, while occurrence indexes, parents and statuses
use primitive arrays. Storage grows with encountered occurrences, not merely
with the number of distinct templates.

Only successfully resolved, type-valid named includes encountered during
evaluation are recorded, including computed names and validation-time execution.
Untaken branches and includes evaluating to ``null`` or ``undef`` produce no
occurrence. Repeated ordinary includes retain their own occurrences and children.
Later references to already loaded unique or declaration templates are marked
``skipped_unique`` or ``skipped_declaration`` and have no synthetic descendants.
An include inside a skipped template is not encountered again.

Structure template invocations are labeled ``create``, not ``include``. The
caller identifies the executing template, including a function's defining
template when applicable; this is not a general function-call trace. Reachable
external object profiles have separate sections, not fabricated include edges.
The final dependency section preserves the same complete file set as ``dep``,
including dependencies that are not represented by include occurrences.

Version 1 JSON format
----------------------

Both compiler formats contain identical UTF-8 JSON after decompression. The
top-level object contains
``format: "depx"``, ``version: 1``, an ordered ``roots`` array of absolute
include directories, a ``profiles`` array sorted by name, and a separate
``dependencies`` array. For example::

    {
      "format": "depx", "version": 1, "roots": ["/templates"],
      "profiles": [{
        "name": "example", "execution_order_version": 1,
        "sites": [{
          "caller": {"name": "example", "source": {
            "name": "example", "type": "PAN",
            "location": {"root": 0, "path": ""}}},
          "target": {"name": "common", "source": {
            "name": "common", "type": "PAN",
            "location": {"root": 0, "path": ""}}},
          "location": {"begin_line": 2, "begin_column": 1,
                       "end_line": 2, "end_column": 17}
        }],
        "occurrences": [{"site": 0, "parent": null, "status": "executed",
                         "execution_order": 1}]
      }],
      "dependencies": [
        {"name": "common", "type": "PAN", "location": {"root": 0, "path": ""}},
        {"name": "example", "type": "PAN", "location": {"root": 0, "path": ""}}
      ]
    }

Site and occurrence identifiers are their array indexes, local to each profile.
Each occurrence references a shared ``site`` and has a ``parent`` that is either
``null`` or an earlier occurrence index. The flat array preserves encounter
order and nesting without deeply nested JSON. Status is ``executed``,
``skipped_unique``, ``skipped_declaration``, or ``create``. Suppressed occurrences
have no children. Caller, target, source, or statement location can be ``null``
when the corresponding metadata is absent.

Each profile has ``execution_order_version: 1``. Occurrences and captured
global-variable events carry a positive ``execution_order`` from one shared
profile-local counter. This orders include/create entries and variable actions,
including reads used to compute include names or create arguments before the
corresponding entry. Occurrence indexes and variable-event ``sequence`` numbers
retain their separate meanings; neither can establish this interleaving alone.
There are no include-exit or timing records, and no ordering across profiles.

A source has separate ``name``, ``type``, and ``location`` fields. The location
is still a load directory, not an inferred source filename. In-root locations
use ``{"root": INDEX, "path": RELATIVE}``, where ``RELATIVE`` is a literal
slash-separated filesystem path; an empty path denotes the root itself. JSON
relative paths are not URI-escaped. Percent signs,
spaces and Unicode characters retain their literal meaning. The first matching
include root wins, observing directory boundaries. Other locations use
``{"uri": ABSOLUTE_FILE_URI}``; absent locations use ``null``. Dependencies
include files that do not correspond to an include occurrence.

Quick text inspection
---------------------

Use the dependency-free ``depx2text.py`` converter to inspect include/create
entries, captured global-variable events and file dependencies as text. Its
Activity section merges occurrence entries and variable events in shared
per-profile execution order, like depviewer. Variable records retain typed
values, read access paths and exact occurrence context. Use depviewer for
interactive search and navigation.

The converter renders captured values, which may contain secrets. Treat its
output as sensitively as the original DEPX file. Capture filters and limits
still apply: a text conversion cannot recover uncaptured or dropped events.

It requires Python 3.7 or newer and uses only the Python standard library. From
a checkout it is ``panc/src/main/scripts/depx2text.py``; compiler bundles install
it as ``bin/depx2text.py``. For example::

    depx2text.py profile.depx.gz
    depx2text.py profile.depx.gz -o profile.txt
    depx2text.py -o profile.txt.gz < profile.depx

The optional input defaults to standard input; ``-`` also selects standard
input. Output defaults to standard output; ``-o PATH`` or ``--output PATH``
selects a file, and ``-o -`` selects standard output. Input and output filenames
ending in ``.gz`` are decompressed and compressed respectively. Standard input
and output are uncompressed. The converter validates the current DEPX schema,
include/dependency fields, shared execution ordering and variable-trace metadata
before opening an output file, and reports invalid input without a traceback.
Legacy DEPX without shared execution ordering is not supported.

The resulting UTF-8 text uses LF line endings and starts with ``depx 3``.
Profile and dependency ordering follows the input; site and occurrence indexes
are local to each profile and assigned in encounter order. Activity records
are sorted by their shared execution order, not grouped by occurrence or
variable. Returning from an include to its parent therefore preserves the
chronological position of subsequent variable events.

The ordered ``root`` table records the absolute include directories. With one
directory, ``//`` denotes that root; with several, ``//0//``, ``//1//`` and so
on denote directories in configured include-search order. Locations beneath a
root carry a URI-escaped relative suffix, for example
``//site/configuration/`` or ``//1//site/configuration/``. Decode the suffix
once and join it to the recorded root to resolve the directory. Locations
outside every root remain absolute file URIs.

Source values use ``NAME TYPE LOCATION`` descriptors, where the location is the
load directory, not the full filename. For example, ``common PAN //`` identifies
the Pan source named ``common`` in ``/templates``. A source without a location
uses ``NAME (TYPE)``; absent metadata is the bare token ``null``.

Each ``site`` record contains caller and target names, source descriptors and
statement location in ``beginLine:beginColumn-endLine:endColumn`` form.
Descriptors occur in site metadata rather than on every occurrence line.
The ``activity`` section identifies include/create records by execution order,
occurrence index, parent and site. Caller, target, location and status follow.
Status is ``executed``, ``skipped-unique``, ``skipped-declaration`` or ``create``.
Variable records include their event sequence, action, variable name, source
location and occurrence context. Typed snapshots distinguish strings, numbers,
booleans and nested collections; assignment and overwrite records retain the
available old and new values, while read records retain their access paths.
Snapshots and access paths use compact typed JSON; non-ASCII characters inside
them use JSON escapes. Collection or string truncation metadata is retained.

Per-profile capture metadata reports selection, completeness, limits and dropped
events. A missing ``global_trace`` section is reported as not captured, not as
an absence of variable activity. Even a complete capture contains only the
events matching its filters. Incomplete capture leaves gaps in Activity;
occurrence entries remain available independently of variable capture limits.

The ``dependencies`` section follows all profiles, with two-space-indented
``file`` records. Names and paths are double-quoted strings. Backslash, double
quote, newline, carriage return and tab are escaped as ``\\\\``, ``\\\"``,
``\\n``, ``\\r`` and ``\\t`` respectively; other ISO control characters use
lowercase four-digit ``\\uXXXX`` escapes. Other characters are preserved. A
quoted ``"null"`` is a string, distinct from missing metadata.

Offline trace viewer
--------------------

Run ``depviewer path/to/profile.depx`` (or ``.depx.gz``) to open the
viewer with the supplied trace already loaded. Supply multiple files,
directories, or a mixture to browse a trace collection::

    depviewer profile-a.depx.gz profile-b.depx.gz
    depviewer /path/to/compiled/profiles

Directories are searched recursively for ``.depx`` and ``.depx.gz``
files without following directory symlinks. Duplicate file paths are listed
once. With multiple traces, select a profile to load it; only its trace is fetched
and decompressed, not the entire collection. The inventory is collected at
startup; restart the launcher to discover newly added files.

Open the **Profile** selector to filter profile names and choose from ten matching
entries at a time. Names initially come from filenames without the
``.depx`` or ``.depx.gz`` suffix; relative directories distinguish
namespaced profiles. Additional profiles inside a trace become available when
that trace is loaded. Selecting a profile loads its trace automatically.

The case-sensitive filter updates as you type and implicitly surrounds your text
with ``*``: entering ``web`` matches names containing ``web``. Explicit ``*``
matches any number of characters and ``?`` matches one character, including path
separators. An empty filter matches all names. This filter is separate from
searching activity inside the displayed profile; typing does not replace it.

From a checkout, the launcher is
``panc/src/main/scripts/depviewer/depviewer``; compiler bundles install it as
``bin/depviewer/depviewer``.
It requires Python 3.9 or newer and ``xdg-open``. Its helper and
``depviewer.html`` must remain
beside the launcher, but the command can run from any working directory.

The launcher serves only the viewer, trace inventory and allowlisted traces on
a token-protected loopback address; it does not upload data or create a temporary
trace copy.
Keep the command running while using the viewer, and press Ctrl+C to stop the
server. Browser reloads require the server to remain running.

Alternatively, open ``panc/src/main/scripts/depviewer/depviewer.html`` directly
in a browser
and select a local file using the picker. This standalone mode needs no server,
installation, or network connection. The viewer accepts JSON schema version 1
only.

Select a profile to browse its chronological **Activity** list. Include/create
entries and captured global-variable assignments, overwrites, reads, and skipped
defaults share execution order. Without variable tracing, only include/create
activity is shown. Repeated includes and skipped unique or declaration includes
retain their distinct occurrence identities. Context breadcrumbs identify each
action's inclusion chain without grouping or rearranging the chronological list.

One activity search matches include templates, source locations, statuses,
variable names, and captured values, including nested dictionary keys and list
values. It is a case-insensitive literal substring filter, distinct from the
Profile selector's glob filter. Results stay in execution order; context does
not insert nonmatching ancestor rows. Values omitted by tracing filters or
capture limits cannot be searched.

Select an activity row for source details and, for variable events, typed values
and indexed access paths. Execution context remains separate from an operation's
definition source, including functions defined in another template. Occurrence
navigation targets the exact include/create entry; profile-root events are
identified separately. Source paths remain text rather than external links.
The dependency inventory is separate from activity. The list describes entry
and action order, not durations or a full call-stack timeline.

Counts describe retained activity only. Capture filters and incomplete-capture
warnings are shown separately from individual value truncation. Variable capture
limits do not remove include entries; an incomplete capture therefore leaves
gaps in the variable activity, not a complete execution history. See
:ref:`global_variable_tracing_contract` for enablement, capture limits, and
the absence of DEPX results on failed builds. Variable values may contain secrets;
treat traced DEPX files as sensitive data.

Gzip loading requires browser support for ``DecompressionStream``. If unavailable,
decompress the file locally and open the resulting ``.depx`` file. The viewer
limits input and decompressed content to 128 MiB; this is a safety limit, not a
guarantee that very large traces will load quickly on every machine.


panc-annotations
================

Name
----

panc-annotations -- process annotations in pan configuration files

Synopsis
--------

panc-annotations
[``--base-dir base-directory``]
[``--output-dir dir``]
[``--java-opts jvm-options``]
[``-v`` \| ``--no-verbose`` \| ``--verbose``]
[``-h`` \| ``--no-help`` \| ``--help``]
[``--version``]
[template ...]

Description
-----------

The ``panc-annotations`` command will process the annotations contains
within pan configuration files within the given base directory.

``--base-dir=``
    Defines a base directory containing all pan configuration files to
    process. The default is value is the current working directory.

``--output-dir=``
    Set where the annotation files will be written. If this option is
    not specified, then the current working directory is used by
    default.

``--java-opts=``
    List of options to use when starting the java virtual machine. These
    are passed directly to the ``java`` command and must be valid.
    Multiple options can be specified by separating them with a space.
    When using multiple options, the full value must be enclosed in
    quotes.

``-v, --no-verbose, --verbose``
    At the end of a compilation, print run statistics including the
    numbers of files processed, total time, and memory used. The default
    is not to print these values.

``-h, --no-help, --help``
    Print a short summary of command usage if requested. No other
    processing is done if this option is given.

``--version``
    Prints pan compiler version.

The ``panc-annotations`` command is just a wrapper script around the
``java`` command to simplify setting various options.

panc-build-stats.pl
===================

Name
----

panc-build-stats.pl -- create a report of panc build statistics

Synopsis
--------

panc-build-stats.pl [``--help``] {logfile}

Description
-----------

The ``panc-build-stats.pl`` script will analyze a panc log file and
report build statistics. The script takes the name of the log file as
its only argument. If no argument is given or the ``--help`` option is
used, a short usage message is printed. *The log file must have been
created with "task" logging enabled.*

The script will extract the time required to execute, to set default
values, to validate the configuration, to write the XML file, and to
write a dependency file. It will also report the "build" time which is
the time for executing, setting defaults, and validating an object file.

The analysis is written to the standard output, but may be saved in a
file using standard IO stream redirection. The format of the file is
appropriate for the R statistical analysis package, but should be
trivial to import into excel or any other analysis package.

Example
-------

If the output from the command is written to the file ``build.txt``,
then the following R script will do a simple analysis of the results.
This will provide statistical results on the various build phases and
show histograms of the distributions.

.. code-block:: r

    # R-script for simple analysis of build report
    bstats <- read.table("build.txt")
    attach(bstats)
    summary(bstats)
    hist(build, nclass=20)
    hist(execute, nclass=20)
    hist(execute, nclass=20)
    hist(defaults, nclass=20)
    hist(validation, nclass=20)
    hist(xml, nclass=20)
    hist(dep, nclass=20)
    detach(bstats)

panc-call-tree.pl
=================

Name
----

panc-call-tree.pl -- create a graph of pan call tree

Synopsis
--------

panc-call-tree.pl [``--help``] [``--format=dot\|hg``] {logfile}

Description
-----------

The ``panc-call-tree.pl`` script will analyze a panc log file and create
a graph of the pan call tree. One output file will be created for each
object template. The script takes the name of the log file as its only
argument. If no argument is given or the ``--help`` option is used, a
short usage message is printed. *The log file must have been created
with "call" logging enabled.*

The graphs are written in either "dot" or "hypergraph" format.
`Graphviz <http://www.graphviz.org/>`__ can be used to visualize graphs
written in dot format.
`Hypergraph <http://hypergraph.sourceforge.net/>`__ can be used to
visualize graphs written in hypergraph format. Note that all "includes"
are shown in the graph; in particular unique and declaration templates
will appear in the graph wherever they are referenced.

panc-compile-stats.pl
=====================

Name
----

panc-compile-stats.pl -- create a report of panc compilation statistics

Synopsis
--------

panc-compile-stats.pl [``--help``] {logfile}

Description
-----------

The ``panc-compile-stats.pl`` script will analyze a panc log file and
report compilation statistics. The script takes the name of the log file
as its only argument. If no argument is given or the ``--help`` option
is used, a short usage message is printed. *The log file must have been
created with "task" logging enabled.*

The script will extract the start time of each compilation and its
duration. This compilation is the time to parse a template file and
create the internal representation of the template. The analysis is
written to the standard output, but may be saved in a file using
standard IO stream redirection. The format of the file is appropriate
for the R statistical analysis package, but should be trivial to import
into excel or any other analysis package.

Example
-------

If the output from the command is written to the file ``compile.txt``,
then the following R script will create a "high-density" plot of the
information. This graph shows a vertical line for each compilation,
where the horizontal location is related to the start time and the
height of the line the duration.

.. code-block:: r

    # R-script for simple analysis of compile report
    cstats <- read.table("compile.txt")
    attach(cstats)
    plot(start/1000, duration, type="h", xlab="time (s)", ylab="duration (ms)")
    detach(cstats)

panc-memory.pl
==============

Name
----

panc-memory.pl -- create a report of panc memory utilization

Synopsis
--------

panc-memory.pl [``--help``] {logfile}

Description
-----------

The ``panc-memory.pl`` script will analyze a panc log file and report on
the memory usage. The script takes the name of the log file as its only
argument. If no argument is given or the ``--help`` option is used, a
short usage message is printed. *The log file must have been created
with "memory" logging enabled.*

The script will extract the heap memory usage of the compiler as a
function of time. The memory use is reported in megabytes and the times
are in milliseconds. Usually one will want to use this information in
conjunction with the thread information to understand the memory use as
it relates to general compiler activity. Note that java uses
sophisticated memory management and garbage collection techniques;
fluctuations in memory usage may not be directly related to the compiler
activity at any instant in time.

Example
-------

If the output from the command is written to the file ``memory.txt``,
then the following R script will create a plot of the memory utilization
as a function of time.

.. code-block:: r

    # R-script for simple analysis of memory report
    mstats <- read.table("memory.txt")
    attach(mstats)
    plot(time/1000, memory, xlab="time (s)", ylab="memory (MB)", type="l")
    detach(mstats)

panc-profiling.pl
=================

Name
----

panc-profiling.pl -- generate profiling information from panc log file

Synopsis
--------

panc-profiling.pl [``--help``] [``--usefunctions``] {logfile}

Description
-----------

The ``panc-profiling.pl`` script will analyze a panc log file and report
profiling information. The script takes the name of the log file as its
first argument. The second argument determines if function call
information will be included (flag=1) or not (flag=0). By default, the
function call information is not included. If no argument is given or
the ``--help`` option is used, a short usage message is printed. *The
log file must have been created with "call" logging enabled.*

Two files are created for each object template: one with 'top-down'
profile information and the other with 'bottom-up' information.

The top-down file contains a text representation of the call tree with
each entry giving the total time spent in that template and any
templates called from that template. At each level, one can use this to
understand the relative time spent in a node and each direct descendant.

The bottom-up file provides how much time is spent directly in each
template (or function), ignoring any time spent in templates called from
it. This allows one to see how much time is spent in each template
regardless of how the template (or function) was called.

All of the timing information is the "wall-clock" time, so other
activity on the machine and the logging itself can influence the output.
Nonetheless, the profiling information should be adequate to understand
inefficient parts of a particular build.

panc-threads.pl
===============

Name
----

panc-threads.pl -- create a report of thread activity

Synopsis
--------

panc-threads.pl [``--help``] {logfile}

Description
-----------

The ``panc-threads.pl`` script will analyze a panc log file and report
on build activity per thread. The script takes the name of the log file
as its only argument. If no argument is given or the ``--help`` option
is used, a short usage message is printed. *The log file must have been
created with "task" logging enabled.*

The script will give the start time of build activity on any particular
thread and the ending time. This can be used to understand the build and
thread activity in a particular compilation. The times are given in
milliseconds relative to the first entry in the log file.

Example
-------

If the output from the command is written to the file ``thread.txt``,
then the following R script will create a plot showing the duration of
the activity on each thread.

.. code-block:: r

    # R-script for simple analysis of thread report
    tstats <- read.table("threads.txt")
    attach(tstats)
    plot(stop/1000,thread, type="n", xlab="time (s)", ylab="thread ID")
    segments(start/1000, thread, stop/1000, thread)
    detach(tstats)
