/*
 * The contents of this file are subject to the terms of the Common Development and
 * Distribution License (the License). You may not use this file except in compliance
 * with the License.
 *
 * You can obtain a copy of the License at legal/CDDLv1.0.txt. See the License for
 * the specific language governing permission and limitations under the License.
 *
 * When distributing Covered Software, include this CDDL Header Notice in each file
 * and include the License file at legal/CDDLv1.0.txt. If applicable, add the following
 * below the CDDL Header, with the fields enclosed by brackets [] replaced by your
 * own identifying information: "Portions copyright [year] [name of copyright owner]".
 *
 * Copyright 2015-2016 ForgeRock AS
 * Portions Copyright 2011 Viliam Repan
 * Portions Copyright 2011 Radovan Semancik
 * Portions Copyright 2026 3A Systems, LLC.
 */
package org.forgerock.openicf.csvfile;

import java.io.BufferedReader;
import java.io.Closeable;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStreamWriter;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermission;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.concurrent.locks.ReentrantReadWriteLock.ReadLock;
import java.util.concurrent.locks.ReentrantReadWriteLock.WriteLock;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.identityconnectors.common.Base64;
import org.identityconnectors.common.StringUtil;
import org.identityconnectors.common.logging.Log;
import org.identityconnectors.common.security.GuardedString;
import org.identityconnectors.common.security.SecurityUtil;
import org.identityconnectors.framework.api.Observer;
import org.identityconnectors.framework.api.operations.batch.BatchEmptyResult;
import org.identityconnectors.framework.api.operations.batch.BatchTask;
import org.identityconnectors.framework.api.operations.batch.BatchTaskExecutor;
import org.identityconnectors.framework.api.operations.batch.CreateBatchTask;
import org.identityconnectors.framework.api.operations.batch.DeleteBatchTask;
import org.identityconnectors.framework.api.operations.batch.UpdateBatchTask;
import org.identityconnectors.framework.api.operations.batch.UpdateType;
import org.identityconnectors.framework.common.exceptions.AlreadyExistsException;
import org.identityconnectors.framework.common.exceptions.ConfigurationException;
import org.identityconnectors.framework.common.exceptions.ConnectorException;
import org.identityconnectors.framework.common.exceptions.ConnectorIOException;
import org.identityconnectors.framework.common.exceptions.InvalidCredentialException;
import org.identityconnectors.framework.common.exceptions.InvalidPasswordException;
import org.identityconnectors.framework.common.exceptions.UnknownUidException;
import org.identityconnectors.framework.common.objects.Attribute;
import org.identityconnectors.framework.common.objects.AttributeInfo;
import org.identityconnectors.framework.common.objects.AttributeInfoBuilder;
import org.identityconnectors.framework.common.objects.BatchResult;
import org.identityconnectors.framework.common.objects.BatchToken;
import org.identityconnectors.framework.common.objects.ConnectorObject;
import org.identityconnectors.framework.common.objects.ConnectorObjectBuilder;
import org.identityconnectors.framework.common.objects.Name;
import org.identityconnectors.framework.common.objects.ObjectClass;
import org.identityconnectors.framework.common.objects.ObjectClassInfo;
import org.identityconnectors.framework.common.objects.ObjectClassInfoBuilder;
import org.identityconnectors.framework.common.objects.OperationOptions;
import org.identityconnectors.framework.common.objects.OperationalAttributeInfos;
import org.identityconnectors.framework.common.objects.OperationalAttributes;
import org.identityconnectors.framework.common.objects.ResultsHandler;
import org.identityconnectors.framework.common.objects.Schema;
import org.identityconnectors.framework.common.objects.SchemaBuilder;
import org.identityconnectors.framework.common.objects.SearchResult;
import org.identityconnectors.framework.common.objects.Subscription;
import org.identityconnectors.framework.common.objects.SyncDelta;
import org.identityconnectors.framework.common.objects.SyncDeltaBuilder;
import org.identityconnectors.framework.common.objects.SyncDeltaType;
import org.identityconnectors.framework.common.objects.SyncResultsHandler;
import org.identityconnectors.framework.common.objects.SyncToken;
import org.identityconnectors.framework.common.objects.Uid;
import org.identityconnectors.framework.common.objects.filter.Filter;
import org.identityconnectors.framework.common.objects.filter.FilterTranslator;
import org.identityconnectors.framework.spi.Configuration;
import org.identityconnectors.framework.spi.Connector;
import org.identityconnectors.framework.spi.ConnectorClass;
import org.identityconnectors.framework.spi.SearchResultsHandler;
import org.identityconnectors.framework.spi.SyncTokenResultsHandler;
import org.identityconnectors.framework.spi.operations.AuthenticateOp;
import org.identityconnectors.framework.spi.operations.BatchOp;
import org.identityconnectors.framework.spi.operations.CreateOp;
import org.identityconnectors.framework.spi.operations.DeleteOp;
import org.identityconnectors.framework.spi.operations.ResolveUsernameOp;
import org.identityconnectors.framework.spi.operations.SchemaOp;
import org.identityconnectors.framework.spi.operations.SearchOp;
import org.identityconnectors.framework.spi.operations.SyncOp;
import org.identityconnectors.framework.spi.operations.TestOp;
import org.identityconnectors.framework.spi.operations.UpdateAttributeValuesOp;
import org.supercsv.cellprocessor.CellProcessorAdaptor;
import org.supercsv.cellprocessor.ift.BoolCellProcessor;
import org.supercsv.cellprocessor.ift.CellProcessor;
import org.supercsv.cellprocessor.ift.DateCellProcessor;
import org.supercsv.cellprocessor.ift.DoubleCellProcessor;
import org.supercsv.cellprocessor.ift.LongCellProcessor;
import org.supercsv.cellprocessor.ift.StringCellProcessor;
import org.supercsv.io.CsvMapReader;
import org.supercsv.io.CsvMapWriter;
import org.supercsv.io.ICsvMapReader;
import org.supercsv.io.ICsvMapWriter;
import org.supercsv.prefs.CsvPreference;
import org.supercsv.quote.AlwaysQuoteMode;
import org.supercsv.util.CsvContext;

/**
 * Main implementation of the CSVFile Connector
 */
@ConnectorClass(displayNameKey = "connector_name.display",
        configurationClass = CSVFileConfiguration.class)
public class CSVFileConnector implements Connector, BatchOp, AuthenticateOp, CreateOp, DeleteOp, ResolveUsernameOp,
        SchemaOp, SearchOp<Filter>, SyncOp, TestOp, UpdateAttributeValuesOp {

    private static final Log log = Log.getLog(CSVFileConnector.class);

    /**
     * CSV file-name to {@link ReentrantReadWriteLock} lookup map. All read/write accesses must be protected by
     * these file-specific locks.
     */
    private static final ConcurrentHashMap<String, ReentrantReadWriteLock> fileNameToLockMap =
            new ConcurrentHashMap<String, ReentrantReadWriteLock>();

    /**
     * CSV file-name to CSV-header lookup map.
     */
    private static final ConcurrentHashMap<String, String[]> fileNameToHeaderMap =
            new ConcurrentHashMap<String, String[]>();

    /**
     * CSV file-name to CSV-header {@link Set}, which is used for fast "contains header" checks.
     */
    private static final ConcurrentHashMap<String, Set<String>> fileNameToHeaderSetMap =
            new ConcurrentHashMap<String, Set<String>>();

    /**
     * Place holder for the {@link Configuration} passed into the init() method
     * {@link CSVFileConnector#init(org.identityconnectors.framework.spi.Configuration)}
     * .
     */
    private CSVFileConfiguration config;

    /**
     * CSV file's path, used for lookup purposes.
     */
    private String csvFilePath;

    /**
     * Encapsulates the quote, delimiter and newline preferences.
     */
    private CsvPreference csvPreference = CsvPreference.STANDARD_PREFERENCE;

    /**
     * Records the number of rows in the CSV file.
     */
    private static final Map<String, Integer> totalRowCount = new ConcurrentHashMap<String, Integer>();

    /**
     * Gets the Configuration context for this connector.
     *
     * @return The current {@link Configuration}
     */
    @Override
    public Configuration getConfiguration() {
        return this.config;
    }

    /**
     * Callback method to receive the {@link Configuration}.
     *
     * @param config
     *            the new {@link Configuration}
     * @see org.identityconnectors.framework.spi.Connector#init(org.identityconnectors.framework.spi.Configuration)
     */
    @Override
    public void init(final Configuration config) {
        this.config = (CSVFileConfiguration) config;
        csvPreference = new CsvPreference.Builder(
                ((CSVFileConfiguration) config).getQuoteCharacter().charAt(0),
                ((CSVFileConfiguration) config).getFieldDelimiter().charAt(0),
                ((CSVFileConfiguration) config).getNewlineString())
                .useQuoteMode(new AlwaysQuoteMode())
                .build();

        // initialize per-file locks and caches, but only if not already initialized
        final File csvFile = ((CSVFileConfiguration) config).getCsvFile();
        csvFilePath = csvFile.getAbsolutePath();
        if (fileNameToLockMap.get(csvFilePath) == null) {
            // we don't care if multiple threads call init() at same time, because only 1 will win at end of this block
            final ICsvMapReader reader = getReader(csvFile);
            final String [] header;
            try {
                header = readHeader(reader);
                fileNameToHeaderMap.put(csvFilePath, header);
            } finally {
                try {
                    reader.close();
                } catch (Exception e) {
                    log.error(e, "Error closing file reader");
                }
            }
            fileNameToHeaderSetMap.put(csvFilePath,
                    Collections.unmodifiableSet(new HashSet<String>(Arrays.asList(header))));

            totalRowCount.put(csvFilePath, -1);

            // this line must be last within this if-block, to preserve concurrency semantics
            fileNameToLockMap.putIfAbsent(csvFilePath, new ReentrantReadWriteLock());
        }
    }

    /**
     * Disposes of the {@link CSVFileConnector}'s resources.
     *
     * @see org.identityconnectors.framework.spi.Connector#dispose()
     */
    @Override
    public void dispose() {
        config = null;
    }

    /******************
     * SPI Operations
     *
     * Implement the following operations using the contract and description
     * found in the Javadoc for these methods.
     ******************/

    /**
     * {@inheritDoc}
     */
    @Override
    public Uid authenticate(final ObjectClass objectClass, final String userName, final GuardedString password,
            final OperationOptions options) {
        isAccount(objectClass);
        if (password == null) {
            throw new InvalidPasswordException("Password cannot be null.");
        }
        return testCredentials(userName, password);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public Uid resolveUsername(final ObjectClass objectClass, final String userName, final OperationOptions options) {
        isAccount(objectClass);
        return testCredentials(userName, null);
    }

    private Uid testCredentials(String name, GuardedString password) {
        if (name == null) {
            throw new InvalidCredentialException("Name cannot be null.");
        }
        Uid uid = findAccount(new Uid(name), password);
        if (uid == null) {
            throw new InvalidCredentialException(String.format("Account %s does not exist.", name));
        }
        return uid;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public Uid create(final ObjectClass objectClass, final Set<Attribute> createAttributes,
            final OperationOptions options) {
        isAccount(objectClass);
        return doCreate(createAttributes);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void delete(final ObjectClass objectClass, final Uid uid, final OperationOptions options) {
        isAccount(objectClass);
        doDelete(uid);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public Schema schema() {
        final String[] header = getHeader();
        ObjectClassInfoBuilder objClassBuilder = new ObjectClassInfoBuilder();
        objClassBuilder.addAllAttributeInfo(createAttributeInfo(header));

        SchemaBuilder builder = new SchemaBuilder(CSVFileConnector.class);
        builder.defineObjectClass(objClassBuilder.build());

        Schema schema = builder.build();
        Set<String> headerNames = fileNameToHeaderSetMap.get(csvFilePath);
        for (AttributeInfo info : ((ObjectClassInfo) schema.getObjectClassInfo().toArray()[0]).getAttributeInfo()) {
            String name = info.getName().equals(Name.NAME)
                    ? config.getHeaderUid()
                    : info.getName().equals(Uid.NAME)
                        ? config.getHeaderUid()
                        : info.getName().equals("__PASSWORD__")
                            ? config.getHeaderPassword()
                            : info.getName();
            if (!headerNames.contains(name)) {
                throw new ConfigurationException("CSV file does not contain required " + name + " column");
            }
        }

        return schema;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public FilterTranslator<Filter> createFilterTranslator(ObjectClass objectClass, OperationOptions options) {
        isAccount(objectClass);
        return CSVFilterTranslator.INSTANCE;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void executeQuery(ObjectClass objectClass, Filter query, ResultsHandler handler, OperationOptions options) {
        isAccount(objectClass);
        if (handler == null) {
            throw new IllegalArgumentException("ResultsHandler cannot be null");
        }

        final String[] header = getHeader();
        ICsvMapReader reader = null;

        final ReadLock lock = fileNameToLockMap.get(csvFilePath).readLock();
        lock.lock();
        try {
            reader = new CsvMapReader(new FileReader(config.getCsvFile()), csvPreference);
            readAndValidateHeader(reader, header);

            if (handler instanceof SearchResultsHandler && totalRowCount.get(csvFilePath) == -1) {
                BufferedReader rowReader = null;
                try {
                    rowReader = new BufferedReader(new FileReader(csvFilePath));
                    while (rowReader.readLine() != null) {
                        totalRowCount.put(csvFilePath, totalRowCount.get(csvFilePath) + 1);
                    }
                } catch (Exception e) {
                    // just leave count at -1
                } finally {
                    if (rowReader != null) {
                        try {
                            rowReader.close();
                        } catch (IOException e) {
                            log.error(e, "Failed to close file {0}", csvFilePath);
                        }
                    }
                }
            }

            final CellProcessor[] processors = getProcessors(header);
            Map<String, Object> entry;

            int pageSize = options == null || options.getPageSize() == null ? 0 : options.getPageSize();
            int rowOffset = 0;
            if (options != null) {
                if (options.getPagedResultsCookie() != null) {
                    try {
                        rowOffset = Integer.valueOf(new String(Base64.decode(options.getPagedResultsCookie())));
                    } catch (Exception e) {
                        throw new ConnectorException("PagedResultsCookie is invalid", e);
                    }
                } else if (options.getPagedResultsOffset() != null) {
                    rowOffset = options.getPagedResultsOffset();
                }
            }
            int nextRowOffset = (pageSize > 0)
                    ? rowOffset + pageSize
                    : 0;
            int resultsHandled = pageSize;

            while ((entry = reader.read(header, processors)) != null) {
                ConnectorObject object = newConnectorObject(entry);
                if (query == null || query.accept(object)) {
                    if (rowOffset-- <= 0) {
                        if (!handler.handle(newConnectorObject(entry))) {
                            break;
                        }
                        if (pageSize > 0 && --resultsHandled <= 0) {
                            break;
                        }
                    }
                }
            }

            if (handler instanceof SearchResultsHandler && totalRowCount.get(csvFilePath) > -1) {
                SearchResult searchResult = new SearchResult(
                        nextRowOffset > totalRowCount.get(csvFilePath)
                                ? null
                                : Base64.encode(String.valueOf(nextRowOffset).getBytes()),
                        SearchResult.CountPolicy.EXACT,
                        totalRowCount.get(csvFilePath),
                        Math.max(0, totalRowCount.get(csvFilePath) - nextRowOffset));
                ((SearchResultsHandler) handler).handleResult(searchResult);
            }
        } catch (FileNotFoundException e) {
            log.error(e, "File {0} does not exist!", config.getCsvFile().toString());
            throw new ConnectorIOException("File " + config.getCsvFile().toString() + " does not exist", e);
        } catch (IOException e) {
            log.error(e, "Error reading from {0}!", config.getCsvFile().toString());
            throw new ConnectorIOException("Error reading from file " + config.getCsvFile().toString(), e);
        } finally {
            if (reader != null) {
                try {
                    reader.close();
                } catch (Exception e) {
                    log.error(e, "Error closing file reader");
                }
            }
            lock.unlock();
        }
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void sync(ObjectClass objectClass, SyncToken token, SyncResultsHandler handler, OperationOptions options) {
        isAccount(objectClass);
        if (handler == null) {
            throw new IllegalArgumentException("ResultsHandler cannot be null");
        }

        final String[] header = getHeader();
        File syncOrigin = null;
        // the snapshots this call copies from the live file; deleted again if the sync fails
        final List<File> copies = new ArrayList<File>(2);
        // a copy of the live file taken before the diff, which reads it instead, so that a change an external
        // writer makes meanwhile is left to the next sync; it becomes the next snapshot once a delta is accepted
        // and the handler did not stop the sync
        File next = null;
        boolean changesProcessed = false;
        // set when the handler returns false: no further delta is offered
        boolean stopped = false;

        // start with a write-lock
        final ReentrantReadWriteLock rwLock = fileNameToLockMap.get(csvFilePath);
        rwLock.writeLock().lock();
        try {
            if (token != null && token.getValue() != null) {
                syncOrigin = snapshotFile(token.getValue());
                if (!syncOrigin.exists()) {
                    // a baseline taken now would hide every delete since the token
                    throw new ConnectorException("Snapshot " + syncOrigin + " of sync token " + token.getValue()
                            + " does not exist, so the changes since that token cannot be reported;"
                            + " reset the sync token");
                }
            } else {
                long timestamp = config.getCsvFile().lastModified();
                syncOrigin = snapshotFile(timestamp);
                try {
                    // a snapshot of this mtime taken by an earlier sync is the baseline, and not this call's to delete
                    if (takeSnapshot(syncOrigin)) {
                        copies.add(syncOrigin);
                    }
                } catch (IOException e) {
                    throw new ConnectorException("Unable to copy CSV file for sync operation", e);
                }
                token = new SyncToken(timestamp);
            }
            scrubSyncFiles(syncOrigin);

            // downgrade to a read-lock
            rwLock.readLock().lock();
        } catch (RuntimeException | Error e) {
            // the read section below deletes the copies only once it is entered
            for (File copy : copies) {
                deleteRewriteFile(copy);
            }
            throw e;
        } finally {
            rwLock.writeLock().unlock();
        }

        // we now have a read-lock unless the above block threw an Exception
        boolean completed = false;
        try {
            // under the read lock, writers in this JVM wait for the copy, and so do readers that start after a writer
            // queued; the mtime is read before the copy is taken: named after a later mtime, a copy that misses a
            // change would be kept over the fresh copy of that mtime, and every sync would report the change again
            final long nextTimestamp = config.getCsvFile().lastModified();
            try {
                next = copyCsvFileForSnapshot();
            } catch (NoSuchFileException e) {
                log.error(e, "File {0} does not exist!", config.getCsvFile().toString());
                throw new ConnectorIOException("File " + config.getCsvFile().toString() + " does not exist", e);
            } catch (IOException e) {
                throw new ConnectorException("Unable to copy CSV file for sync operation", e);
            }

            final MessageDigest digest = newFingerprintDigest();
            // uid of every current row -> fingerprint of the first origin row with that uid, null while there is none
            final Map<String, byte[]> index = new HashMap<String, byte[]>();

            // Compare the headers first, so a mismatch does not wait for a pass over the current file
            ICsvMapReader reader = null;
            try {
                reader = new CsvMapReader(new FileReader(syncOrigin), csvPreference);
                compareHeaders(readHeader(reader));
            } catch (FileNotFoundException e) {
                log.error(e, "File {0} does not exist!", syncOrigin.toString());
                throw new ConnectorIOException("File " + syncOrigin.toString() + " does not exist", e);
            } finally {
                if (reader != null) {
                    try {
                        reader.close();
                    } catch (Exception e) {
                        log.error(e, "Error closing file reader");
                    }
                }
            }

            // Index current uids
            reader = null;
            try {
                reader = new CsvMapReader(new FileReader(next), csvPreference);

                final CellProcessor[] processors = getProcessors(header);

                Map<String, Object> entry;
                reader.read(header, processors); //consume header
                while ((entry = reader.read(header, processors)) != null) {
                    final String uid = (String) entry.get(config.getHeaderUid());
                    if (StringUtil.isBlank(uid)) {
                        // otherwise an origin row without a uid would match this row and never be reported
                        throw new IllegalArgumentException(String.format("Line %d of %s has no %s value",
                                reader.getLineNumber(), config.getCsvFile().toString(), config.getHeaderUid()));
                    }
                    index.put(uid, null);
                }
            } catch (FileNotFoundException e) {
                log.error(e, "Copy {0} of {1} does not exist!", next.toString(), config.getCsvFile().toString());
                throw new ConnectorIOException("File " + config.getCsvFile().toString() + " does not exist", e);
            } catch (IOException e) {
                log.error(e, "Error reading from copy {0} of {1}!", next.toString(), config.getCsvFile().toString());
                throw new ConnectorIOException("Error reading from file " + config.getCsvFile().toString(), e);
            } finally {
                if (reader != null) {
                    try {
                        reader.close();
                    } catch (Exception e) {
                        log.error(e, "Error closing file reader");
                    }
                }
            }

            // Sync deletes
            reader = null;
            try {
                reader = new CsvMapReader(new FileReader(syncOrigin), csvPreference);
                String[] originHeader = readHeader(reader);

                final CellProcessor[] processors = getProcessors(originHeader);

                Map<String, Object> entry;
                while ((entry = reader.read(originHeader, processors)) != null) {
                    final String uid = (String) entry.get(config.getHeaderUid());
                    if (StringUtil.isBlank(uid)) {
                        // a row without a uid was never reported, so there is no object to delete
                        log.warn("Skipping line {0} of {1}: it has no {2} value",
                                String.valueOf(reader.getLineNumber()), syncOrigin.toString(), config.getHeaderUid());
                        continue;
                    }
                    if (!index.containsKey(uid)) {
                        SyncDelta delta = generateSyncDelta(SyncDeltaType.DELETE, newConnectorObject(entry), token);
                        final boolean more = handler.handle(delta);
                        // the handler may have stored the token of this delta, so its snapshot must stay
                        copies.clear();
                        if (!more) {
                            // no later pass runs
                            stopped = true;
                            break;
                        }
                        changesProcessed = true;
                    } else if (index.get(uid) == null) {
                        index.put(uid, fingerprint(entry, digest));
                    }
                }
            } catch (FileNotFoundException e) {
                log.error(e, "File {0} does not exist!", syncOrigin.toString());
                throw new ConnectorIOException("File " + syncOrigin.toString() + " does not exist", e);
            } catch (IOException e) {
                log.error(e, "Error reading from {0}!", syncOrigin.toString());
                throw new ConnectorIOException("Error reading from file " + syncOrigin.toString(), e);
            } finally {
                if (reader != null) {
                    try {
                        reader.close();
                    } catch (Exception e) {
                        log.error(e, "Error closing file reader");
                    }
                }
            }

            // Sync creates/updates
            // skipped after a stop: the origin rows the delete pass did not read have no fingerprint, so this
            // pass would report them as CREATEs
            if (!stopped) {
                reader = null;
                try {
                    reader = new CsvMapReader(new FileReader(next), csvPreference);

                    final CellProcessor[] processors = getProcessors(header);

                    Map<String, Object> entry;
                    reader.read(header, processors); //consume header
                    while ((entry = reader.read(header, processors)) != null) {
                        final byte[] originFingerprint = index.get(entry.get(config.getHeaderUid()));
                        final SyncDeltaType type;
                        if (originFingerprint == null) {
                            type = SyncDeltaType.CREATE;
                        } else if (!Arrays.equals(originFingerprint, fingerprint(entry, digest))) {
                            type = SyncDeltaType.UPDATE;
                        } else {
                            continue;
                        }
                        SyncDelta delta = generateSyncDelta(type, newConnectorObject(entry), token);
                        final boolean more = handler.handle(delta);
                        // the handler may have stored the token of this delta, so its snapshot must stay
                        copies.clear();
                        if (!more) {
                            stopped = true;
                            break;
                        }
                        changesProcessed = true;
                    }
                } catch (FileNotFoundException e) {
                    log.error(e, "Copy {0} of {1} does not exist!", next.toString(), config.getCsvFile().toString());
                    throw new ConnectorIOException("File " + config.getCsvFile().toString() + " does not exist", e);
                } catch (IOException e) {
                    log.error(e, "Error reading from copy {0} of {1}!", next.toString(),
                            config.getCsvFile().toString());
                    throw new ConnectorIOException("Error reading from file " + config.getCsvFile().toString(), e);
                } finally {
                    if (reader != null) {
                        try {
                            reader.close();
                        } catch (Exception e) {
                            log.error(e, "Error closing file reader");
                        }
                    }
                }
            }

            // a stopped sync takes no snapshot and returns the token its deltas carry, so the next sync offers
            // every delta of this one again
            if (changesProcessed && !stopped) {
                syncOrigin = snapshotFile(nextTimestamp);
                try {
                    Files.move(next.toPath(), syncOrigin.toPath());
                    // the name is free again, and createRewriteFile may hand it to a writer
                    next = null;
                    copies.add(syncOrigin);
                    token = new SyncToken(nextTimestamp);
                } catch (FileAlreadyExistsException e) {
                    // taken by an earlier sync of the same changes, such as another consumer's; not added to copies.
                    // Named after the mtime read before its copy, one taken in another JVM may also hold a later
                    // write, which this sync has not reported: then the token stays, and the next sync reports these
                    // changes again instead of never reporting that write
                    if (sameBytes(syncOrigin, next)) {
                        token = new SyncToken(nextTimestamp);
                    }
                } catch (IOException e) {
                    throw new ConnectorException("Unable to copy CSV file for sync operation", e);
                }
            }

            if (handler instanceof SyncTokenResultsHandler) {
                ((SyncTokenResultsHandler) handler).handleResult(token);
            }
            completed = true;
        } finally {
            try {
                if (!completed) {
                    // a kept copy could be handed out by getLatestSyncToken; deleted before the read lock is
                    // released, which, like the write lock, keeps every other sync in this JVM out, as one could
                    // reuse the copy
                    for (File copy : copies) {
                        deleteRewriteFile(copy);
                    }
                }
            } finally {
                rwLock.readLock().unlock();
                if (next != null) {
                    // not a snapshot, so no other sync reads it
                    deleteRewriteFile(next);
                }
            }
        }
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public SyncToken getLatestSyncToken(ObjectClass objectClass) {
        isAccount(objectClass);

        final ReadLock lock = fileNameToLockMap.get(csvFilePath).readLock();
        lock.lock();
        try {
            final List<Map.Entry<Long, File>> snapshots = listSnapshots();
            if (!snapshots.isEmpty()) {
                // the snapshot taken last, which the scrub keeps longest
                return new SyncToken(snapshots.get(snapshots.size() - 1).getKey());
            }
            // every token handed out has a snapshot, so the first sync from it reports every change made since
            final long timestamp = config.getCsvFile().lastModified();
            try {
                takeSnapshot(snapshotFile(timestamp));
            } catch (IOException e) {
                throw new ConnectorException("Unable to copy CSV file for sync operation", e);
            }
            return new SyncToken(timestamp);
        } finally {
            lock.unlock();
        }
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void test() {
        config.validate();

        // validate header
        if (fileNameToHeaderSetMap.get(csvFilePath).size() != getHeader().length) {
            throw new ConnectorException("Header contains duplicate columns");
        }
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public Uid update(ObjectClass objectClass, Uid uid, Set<Attribute> attributes, OperationOptions options) {
        isAccount(objectClass);
        return doUpdate(UpdateType.UPDATE, uid, attributes);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public Uid addAttributeValues(ObjectClass objectClass, Uid uid, Set<Attribute> attributes,
            OperationOptions options) {
        isAccount(objectClass);
        return doUpdate(UpdateType.ADDVALUES, uid, attributes);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public Uid removeAttributeValues(ObjectClass objectClass, Uid uid, Set<Attribute> attributes,
            OperationOptions options) {
        isAccount(objectClass);
        return doUpdate(UpdateType.REMOVEVALUES, uid, attributes);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public Subscription executeBatch(List<BatchTask> batchTasks, Observer<BatchResult> observer,
            OperationOptions operationOptions) {
        if (observer == null) {
            throw new ConnectorException("BatchResult Observer cannot be null");
        }
        BatchTaskExecutorImpl executor = new BatchTaskExecutorImpl();
        int taskId = 0;
        for (int i = 0; i < batchTasks.size(); i++) {
            BatchTask task = batchTasks.get(i);
            try {
                observer.onNext(new BatchResult(task.execute(executor), null, String.valueOf(taskId++),
                        i == batchTasks.size() - 1, false));
            } catch (Exception e) {
                observer.onError(e);
            }
        }
        observer.onCompleted();
        return new Subscription() {
            @Override
            public void close() {}

            @Override
            public boolean isUnsubscribed() {
                return true;
            }

            @Override
            public Object getReturnValue() {
                return null;
            }
        };
    }

    private class BatchTaskExecutorImpl implements BatchTaskExecutor {
        @Override
        public Uid execute(CreateBatchTask task) {
            return doCreate(task.getCreateAttributes());
        }

        @Override
        public BatchEmptyResult execute(DeleteBatchTask task) {
            doDelete(task.getUid());
            return null;
        }

        @Override
        public Uid execute(UpdateBatchTask task) {
            return doUpdate(task.getUpdateType(), task.getUid(), task.getAttributes());
        }
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public Subscription queryBatch(BatchToken batchToken, Observer<BatchResult> observer,
            OperationOptions operationOptions) {
        return null;
    }



    private void isAccount(ObjectClass objectClass) {
        if (objectClass == null || !objectClass.equals(ObjectClass.ACCOUNT)) {
            throw new IllegalArgumentException(String.format("Operation requires ObjectClass %s, received %s",
                    ObjectClass.ACCOUNT_NAME, objectClass));
        }
    }

    private Uid findAccount(final Uid uid, final GuardedString password) {
        if ((password != null && config.getHeaderPassword() == null)
                || (uid == null && config.getHeaderUid() == null)) {
            return null;
        }

        final String[] header = getHeader();
        final Set<String> headerSet = fileNameToHeaderSetMap.get(csvFilePath);
        ICsvMapReader reader = null;

        final ReadLock lock = fileNameToLockMap.get(csvFilePath).readLock();
        lock.lock();
        try {
            reader = new CsvMapReader(new FileReader(config.getCsvFile()), csvPreference);

            if (password != null && !headerSet.contains(config.getHeaderPassword())) {
                throw new ConfigurationException("Password column must be defined and exist in the CSV.");
            }

            readAndValidateHeader(reader, header);
            final CellProcessor[] processors = getProcessors(header);

            Map<String, Object> entry;
            while ((entry = reader.read(header, processors)) != null) {
                if (uid != null && uid.getUidValue().equals(entry.get(config.getHeaderUid()))) {
                    Uid foundUid = new Uid((String) entry.get(config.getHeaderUid()));
                    if (password == null) {
                        return foundUid;
                    }
                    final Map<String, Object> finalEntry = entry;
                    password.access(new GuardedString.Accessor() {
                        @Override
                        public void access(char[] chars) {
                            if (!new String(chars).equals(finalEntry.get(config.getHeaderPassword()))) {
                                throw new InvalidPasswordException("Invalid username and/or password.");
                            }
                        }
                    });
                    return foundUid;
                }
            }
        } catch (FileNotFoundException e) {
            log.error(e, "File {0} does not exist!", config.getCsvFile().toString());
            throw new ConnectorIOException("File " + config.getCsvFile().toString() + " does not exist", e);
        } catch (IOException e) {
            log.error(e, "Error reading from {0}!", config.getCsvFile().toString());
            throw new ConnectorIOException("Error reading from file " + config.getCsvFile().toString(), e);
        } finally {
            if (reader != null) {
                try {
                    reader.close();
                } catch (Exception e) {
                    log.error(e, "Error closing file reader");
                }
            }
            lock.unlock();
        }
        return null;
    }

    private String[] getHeader() {
        return fileNameToHeaderMap.get(csvFilePath);
    }

    private String[] readHeader(ICsvMapReader reader) {
        String[] hdr;

        try {
            hdr = reader.getHeader(true);
        } catch (IOException e) {
            log.error(e, "Error reading from {0}!", config.getCsvFile().toString());
            throw new ConnectorIOException("Error reading from file " + config.getCsvFile().toString(), e);
        }

        for (int i = 0; hdr != null && i < hdr.length; i++) {
            if (null == hdr[i]) {
                // It might be null if "" is used as a header or if an extra delimiter is in the header.
                throw new ConfigurationException(
                        "Invalid empty header.  Verify the format in the file " + config.getCsvFile().toString());
            }
            hdr[i] = hdr[i].trim();
        }

        return hdr;
    }

    private void readAndValidateHeader(ICsvMapReader reader, String[] expectedHeader) {
        if (!Arrays.equals(expectedHeader, readHeader(reader))) {
            throw new ConfigurationException(
                    "CSV header has changed since the connector was initialized: " + config.getCsvFile());
        }
    }

    private ICsvMapReader getReader(File file) {
        try {
            return new CsvMapReader(new FileReader(file), csvPreference);
        } catch (FileNotFoundException e) {
            log.error(e, "File {0} does not exist!", file.toString());
            throw new ConnectorIOException("File " + file.toString() + " does not exist", e);
        }
    }

    private List<AttributeInfo> createAttributeInfo(String[] names) {
        List<AttributeInfo> infos = new ArrayList<AttributeInfo>();
        for (String name : names) {
            if (name.equals(config.getHeaderUid())) {
                infos.add(new AttributeInfoBuilder(Uid.NAME).build());
                continue;
            }
            if (name.equals(config.getHeaderPassword())) {
                infos.add(OperationalAttributeInfos.PASSWORD);
                continue;
            }

            AttributeInfoBuilder builder = new AttributeInfoBuilder(name);
            if (name.equals(config.getHeaderPassword())) {
                builder.setType(GuardedString.class);
            } else {
                builder.setType(String.class);
            }
            infos.add(builder.build());
        }

        return infos;
    }

    private ConnectorObject newConnectorObject(Map<String,Object> entry) {
        ConnectorObjectBuilder builder = new ConnectorObjectBuilder();
        for (String col : getHeader()) {
            if (entry.containsKey(col) && entry.get(col) != null) {
                if (col.equals(config.getHeaderUid())) {
                    builder.setUid((String) entry.get(col));
                    builder.setName((String) entry.get(col));
                    builder.addAttribute(col, entry.get(col));
                } else if (col.equals(config.getHeaderPassword())) {
                    builder.addAttribute(OperationalAttributes.PASSWORD_NAME,
                            new GuardedString(((String) entry.get(col)).toCharArray()));
                } else {
                    builder.addAttribute(col, entry.get(col));
                }
            }
        }
        return builder.build();
    }

    private SyncDelta generateSyncDelta(SyncDeltaType type, ConnectorObject object, SyncToken token) {
        SyncDeltaBuilder builder = new SyncDeltaBuilder();
        builder.setDeltaType(type);
        builder.setUid(object.getUid());
        builder.setToken(token);
        builder.setObject(object);
        return builder.build();
    }

    private static MessageDigest newFingerprintDigest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new ConnectorException("SHA-256 is not available", e);
        }
    }

    /**
     * Hashes the values of the header columns by name, so the column order of the file does not matter. Every
     * value is length-prefixed and a null value has its own marker, so neither shifted value boundaries nor an
     * empty cell against a blank one produce the same fingerprint.
     */
    private byte[] fingerprint(Map<String, Object> entry, MessageDigest digest) {
        for (String col : getHeader()) {
            final Object value = entry.get(col);
            if (value == null) {
                updateLength(digest, -1);
            } else {
                final byte[] bytes = value.toString().getBytes(StandardCharsets.UTF_8);
                updateLength(digest, bytes.length);
                digest.update(bytes);
            }
        }
        return digest.digest();
    }

    private static void updateLength(MessageDigest digest, int length) {
        digest.update((byte) (length >>> 24));
        digest.update((byte) (length >>> 16));
        digest.update((byte) (length >>> 8));
        digest.update((byte) length);
    }

    /**
     * Returns the sync snapshot of the CSV file of the given mtime, {@code <csv>.<mtime>}. Its path is absolute, as are
     * those {@link #listSnapshots()} lists, so that it equals its listed file even for a CSV file named without a
     * directory, which has no parent file.
     */
    private File snapshotFile(Object mtime) {
        final File csv = config.getCsvFile().getAbsoluteFile();
        return new File(csv.getParentFile(), csv.getName() + "." + mtime);
    }

    /**
     * Lists the sync snapshots of the CSV file, {@code <csv>.<13-digit mtime>}, each by its token, the mtime in its
     * name, in the order they were taken. The name is matched exactly, so the snapshots of another CSV file in the
     * same directory are never listed. A snapshot is a copy given the time of its copy as its mtime and renamed into
     * place, see {@link #copyCsvFileForSnapshot()}; its name follows that order only as long as the mtime of the CSV
     * file never moves back, as it does on a restore from a backup. Snapshots of one own mtime, such as those taken in
     * one tick of a coarse file system clock, keep the order of their names.
     */
    private List<Map.Entry<Long, File>> listSnapshots() {
        final File dataDir = config.getCsvFile().getAbsoluteFile().getParentFile();
        final String[] names = dataDir.list();
        if (names == null) {
            throw new ConnectorIOException("Unable to list the files of " + dataDir);
        }
        final Pattern snapshotName = Pattern.compile(Pattern.quote(config.getCsvFile().getName()) + "\\.([0-9]{13})");
        final TreeMap<Long, File> byName = new TreeMap<Long, File>();
        for (String name : names) {
            final Matcher matcher = snapshotName.matcher(name);
            if (matcher.matches()) {
                byName.put(Long.valueOf(matcher.group(1)), new File(dataDir, name));
            }
        }
        final Map<File, Long> taken = new HashMap<File, Long>();
        for (File snapshot : byName.values()) {
            taken.put(snapshot, snapshot.lastModified());
        }
        final List<Map.Entry<Long, File>> snapshots = new ArrayList<Map.Entry<Long, File>>(byName.entrySet());
        // a stable sort, so the snapshots of one own mtime stay in the order of their names
        Collections.sort(snapshots, (a, b) -> Long.compare(taken.get(a.getValue()), taken.get(b.getValue())));
        return snapshots;
    }

    /**
     * Deletes the snapshots taken before the {@code syncFileRetentionCount} last ones, except the snapshot this sync
     * reads. Runs under the write lock, so no sync in this JVM reads a snapshot while it is deleted; one in another
     * JVM may. A snapshot that cannot be deleted, such as one still open on Windows, is logged and kept.
     */
    private void scrubSyncFiles(File syncOrigin) {
        final List<Map.Entry<Long, File>> snapshots = listSnapshots();
        int surplus = snapshots.size() - config.getSyncFileRetentionCount();
        for (Map.Entry<Long, File> snapshot : snapshots) {
            if (surplus-- <= 0) {
                break;
            }
            if (!snapshot.getValue().equals(syncOrigin)) {
                deleteRewriteFile(snapshot.getValue());
            }
        }
    }

    private void compareHeaders(String[] header2) {
        List<String> hdr1 = Arrays.asList(getHeader());
        List<String> hdr2 = Arrays.asList(header2);

        for (String col : hdr1) {
            if (!hdr2.contains(col)) {
                throw new ConnectorException("Headers do not match");
            }
        }
        for (String col : hdr2) {
            if (!hdr1.contains(col)) {
                throw new ConnectorException("Headers do not match");
            }
        }
    }

    private Uid doCreate(Set<Attribute> attributes) {
        if (attributes == null || attributes.size() == 0) {
            throw new IllegalArgumentException("Attributes may not be null or empty.");
        }
        Uid uid = null;
        Map<String,Object> attrMap = new HashMap<String, Object>();
        for (Attribute attr : attributes) {
            if (attr.getName().equals(Uid.NAME) || attr.getName().equals(Name.NAME) ||
                    attr.getName().equals(config.getHeaderUid())) {
                uid = new Uid((String) attr.getValue().get(0));
            }
            if (attr.getName().equals(OperationalAttributes.PASSWORD_NAME)
                    && attr.getValue().get(0) instanceof GuardedString) {
                attrMap.put(getHeaderNameForAttrName(attr.getName()),
                        SecurityUtil.decrypt((GuardedString) attr.getValue().get(0)));
            } else {
                attrMap.put(getHeaderNameForAttrName(attr.getName()), attr.getValue().get(0));
            }
        }

        if (uid == null) {
            uid = new Uid(UUID.randomUUID().toString());
        } else if (findAccount(uid, null) != null) {
            throw new AlreadyExistsException(String.format("Account %s already exists.", uid.getUidValue()));
        }

        final String[] header = getHeader();

        // Order the attributes for insertion
        Map<String, Object> colMap = new LinkedHashMap<String, Object>();
        for (String col : header) {
            if (col.equals(config.getHeaderUid())) {
                colMap.put(col, uid.getUidValue());
            } else {
                colMap.put(col, attrMap.containsKey(col) ? attrMap.get(col) : null);
            }
        }

        ICsvMapWriter mapWriter = null;

        final WriteLock lock = fileNameToLockMap.get(csvFilePath).writeLock();
        lock.lock();
        try {
            try (ICsvMapReader reader = getReader(config.getCsvFile())) {
                readAndValidateHeader(reader, header);
            }

            mapWriter = new CsvMapWriter(new FileWriter(config.getCsvFile(), true), csvPreference);
            final CellProcessor[] processors = getProcessors(header);
            mapWriter.write(colMap, header, processors);
            adjustRowCount(1);
        } catch (IOException e) {
            throw new ConnectorException("Failed to create object", e);
        } finally {
            try {
                if (mapWriter != null) {
                    mapWriter.close();
                }
            } catch (Exception e) {
                log.error(e, "Failed to close CSV file after create");
            } finally {
                lock.unlock();
            }
        }

        return uid;
    }

    private void doDelete(Uid uid) {
        if (uid == null) {
            throw new IllegalArgumentException("Uid cannot be null");
        }

        final String[] header = getHeader();
        ICsvMapReader reader = null;
        ICsvMapWriter writer = null;
        File tmp = null;
        FileOutputStream copy = null;
        boolean rewritten = false;

        final WriteLock lock = fileNameToLockMap.get(csvFilePath).writeLock();
        lock.lock();
        try {
            reader = new CsvMapReader(new FileReader(config.getCsvFile()), csvPreference);
            readAndValidateHeader(reader, header);
            tmp = createRewriteFile();
            // the stream is closed on its own: a FileWriter whose final flush fails
            // leaves it open (JDK 8-21), and Windows can not delete an open file
            copy = new FileOutputStream(tmp);
            writer = new CsvMapWriter(new OutputStreamWriter(copy), csvPreference);

            writer.writeHeader(header);

            final CellProcessor[] processors = getProcessors(header);

            Map<String, Object> entry;
            boolean found = false;
            while ((entry = reader.read(header, processors)) != null) {
                String sUid = (String) entry.get(config.getHeaderUid());
                if (!uid.getUidValue().equals(sUid)) {
                    writer.write(entry, header, processors);
                } else {
                    found = true;
                }
            }
            if (!found) {
                throw new UnknownUidException("Object for uid " + uid.toString() + " does not exist");
            }
            // the last rows reach the copy only here: a failure must not replace the CSV
            completeRewrite(writer, copy);
            rewritten = true;
        } catch (FileNotFoundException e) {
            log.error(e, "File {0} does not exist!", config.getCsvFile().toString());
            throw new ConnectorIOException("File " + config.getCsvFile().toString() + " does not exist", e);
        } catch (IOException e) {
            log.error(e, "Error reading from {0}!", config.getCsvFile().toString());
            throw new ConnectorIOException("Error reading from file " + config.getCsvFile().toString(), e);
        } finally {
            try {
                closeQuietly(reader, "reader");
                closeQuietly(writer, "writer");
                closeQuietly(copy, "copy");
                finishRewrite(tmp, rewritten);
                if (rewritten) {
                    adjustRowCount(-1);
                }
            } finally {
                lock.unlock();
            }
        }
    }

    private Uid doUpdate(UpdateType type, Uid uid, Set<Attribute> attributes) {
        Uid updated = null;
        if (uid == null) {
            throw new IllegalArgumentException("Uid may not be null");
        }
        if (attributes == null) {
            throw new IllegalArgumentException("Attribute set may not be null");
        }

        final String[] header = getHeader();
        ICsvMapReader reader = null;
        ICsvMapWriter writer = null;
        File tmp = null;
        FileOutputStream copy = null;
        boolean rewritten = false;

        final WriteLock lock = fileNameToLockMap.get(csvFilePath).writeLock();
        lock.lock();
        try {
            reader = new CsvMapReader(new FileReader(config.getCsvFile()), csvPreference);
            readAndValidateHeader(reader, header);
            tmp = createRewriteFile();
            // the stream is closed on its own: a FileWriter whose final flush fails
            // leaves it open (JDK 8-21), and Windows can not delete an open file
            copy = new FileOutputStream(tmp);
            writer = new CsvMapWriter(new OutputStreamWriter(copy), csvPreference);

            writer.writeHeader(header);

            final CellProcessor[] processors = getProcessors(header);

            Map<String, Object> entry;
            while ((entry = reader.read(header, processors)) != null) {
                String sUid = (String) entry.get(config.getHeaderUid());
                if (uid.getUidValue().equals(sUid)) {
                    for (Attribute attr : attributes) {
                        if (type.equals(UpdateType.REMOVEVALUES)) {
                            entry.remove(getHeaderNameForAttrName(attr.getName()));
                        } else {
                            entry.put(getHeaderNameForAttrName(attr.getName()), getAttributeValue(attr));
                        }
                    }
                    updated = new Uid((String) entry.get(config.getHeaderUid()));
                }
                writer.write(entry, header, processors);
            }
            if (updated == null) {
                throw new UnknownUidException("Uid " + uid.getUidValue() + " does not exist");
            }
            // the last rows reach the copy only here: a failure must not replace the CSV
            completeRewrite(writer, copy);
            rewritten = true;
        } catch (FileNotFoundException e) {
            log.error(e, "File {0} does not exist!", config.getCsvFile().toString());
            throw new ConnectorIOException("File " + config.getCsvFile().toString() + " does not exist", e);
        } catch (IOException e) {
            log.error(e, "Error reading from {0}!", config.getCsvFile().toString());
            throw new ConnectorIOException("Error reading from file " + config.getCsvFile().toString(), e);
        } finally {
            try {
                closeQuietly(reader, "reader");
                closeQuietly(writer, "writer");
                closeQuietly(copy, "copy");
                finishRewrite(tmp, rewritten);
            } finally {
                lock.unlock();
            }
        }

        return updated;
    }

    /**
     * Creates the file a rewritten copy of the CSV is assembled in: next to
     * the CSV, so that the copy can take its place with a rename on the same
     * file system, and readable by its owner only, so that the data is not
     * exposed to other local users while it is being written.
     * <p>
     * A copy left behind by a process that died while writing it is not
     * removed automatically - another JVM may be rewriting the same CSV, and
     * the write lock is per JVM: delete {@code <csv>.<digits>.tmp} files by
     * hand while no connector is running against the CSV.
     */
    File createRewriteFile() throws IOException {
        File csv = config.getCsvFile().getAbsoluteFile();
        return Files.createTempFile(csv.getParentFile().toPath(), csv.getName() + ".", ".tmp")
                .toFile();
    }

    /**
     * Copies the CSV into a file made by {@link #createRewriteFile()}, which
     * is deleted again if the copy fails. Unlike a rewritten copy, this one
     * takes the mode of the CSV, as a sync snapshot does. A copy left behind
     * by a process that died while making it is not removed automatically
     * either: delete {@code <csv>.<digits>.tmp} files by hand.
     */
    File copyCsvFile() throws IOException {
        final File copy = createRewriteFile();
        boolean copied = false;
        try {
            Files.copy(config.getCsvFile().toPath(), copy.toPath(), StandardCopyOption.REPLACE_EXISTING);
            copied = true;
            return copy;
        } finally {
            if (!copied) {
                deleteRewriteFile(copy);
            }
        }
    }

    /**
     * Copies the CSV file for a sync snapshot, with the time of the copy as its mtime, which orders the snapshots in
     * {@link #listSnapshots()}. {@code Files.copy} gives a copy that mtime on Linux and macOS only: on Windows its
     * {@code CopyFileEx} keeps the mtime of the CSV file. A copy whose mtime cannot be set is logged and used as it is;
     * one deleted meanwhile fails the read that follows.
     */
    private File copyCsvFileForSnapshot() throws IOException {
        final File copy = copyCsvFile();
        try {
            Files.setLastModifiedTime(copy.toPath(), FileTime.fromMillis(System.currentTimeMillis()));
        } catch (IOException e) {
            log.warn(e, "Could not set the mtime of copy {0} of {1} to the time of the copy", copy,
                    config.getCsvFile());
        }
        return copy;
    }

    /**
     * Takes a snapshot of the CSV file: a complete copy, renamed into place, so that no snapshot is ever seen
     * half-written. Makes nothing if a snapshot of that name exists, as it holds the same mtime of the CSV file.
     *
     * @return whether this call made the snapshot
     */
    private boolean takeSnapshot(File snapshot) throws IOException {
        if (snapshot.exists()) {
            return false;
        }
        final File copy = copyCsvFileForSnapshot();
        boolean moved = false;
        try {
            Files.move(copy.toPath(), snapshot.toPath());
            moved = true;
        } catch (FileAlreadyExistsException e) {
            // taken meanwhile by another process
        } finally {
            if (!moved) {
                // once moved, the name is free again, and createRewriteFile may hand it to a writer
                deleteRewriteFile(copy);
            }
        }
        return moved;
    }

    /**
     * Whether an existing snapshot holds the same bytes as a copy of the CSV file. A snapshot that cannot be read,
     * such as one deleted meanwhile in another JVM, does not, and is logged.
     */
    private static boolean sameBytes(File snapshot, File copy) {
        try (InputStream in = Files.newInputStream(snapshot.toPath());
                InputStream other = Files.newInputStream(copy.toPath())) {
            if (Files.size(snapshot.toPath()) != Files.size(copy.toPath())) {
                return false;
            }
            final byte[] buffer = new byte[8192];
            final byte[] otherBuffer = new byte[buffer.length];
            int length;
            do {
                length = in.readNBytes(buffer, 0, buffer.length);
                if (other.readNBytes(otherBuffer, 0, otherBuffer.length) != length
                        || !Arrays.equals(buffer, 0, length, otherBuffer, 0, length)) {
                    return false;
                }
            } while (length > 0);
            return true;
        } catch (IOException e) {
            log.warn(e, "Could not compare {0} with {1}", snapshot, copy);
            return false;
        }
    }

    /**
     * Keeps the cached row count in step with a create or a delete. A count
     * that has not been taken yet (-1) stays so: the next paged search takes it.
     */
    private void adjustRowCount(int delta) {
        Integer count = totalRowCount.get(csvFilePath);
        if (count != null && count > -1) {
            totalRowCount.put(csvFilePath, count + delta);
        }
    }

    /**
     * Writes the last rows of a rewrite to its copy, syncs the copy to disk and
     * closes it. The copy is on disk before it is renamed over the CSV, so that
     * a crash can not leave the CSV name pointing to a copy whose data was never
     * written. It is synced through its own stream: unlike
     * {@link FileChannel#force}, {@link java.io.FileDescriptor#sync} does not
     * fail on a thread whose interrupt flag is set.
     */
    void completeRewrite(ICsvMapWriter writer, FileOutputStream copy) throws IOException {
        writer.flush();
        copy.getFD().sync();
        writer.close();
    }

    /**
     * Puts the rewritten copy in place of the CSV when the rewrite completed:
     * the copy, synced to disk by {@link #completeRewrite}, takes over the
     * CSV's group if the process may set it and the CSV's mode bits (the owner
     * becomes the process's user), and is renamed over the CSV. When the group
     * can not be set, the copy keeps the process's group and gets no group
     * permissions. When the mode bits can not be set (a file system whose modes
     * are fixed by the mount), the copy keeps the mode it was created with. A
     * copy that is not put in place - of a rewrite that failed half-way, or one
     * whose replacement failed - is discarded so that the CSV stays as it was.
     */
    private void finishRewrite(File tmp, boolean rewritten) {
        if (tmp == null) {
            return;
        }
        if (!rewritten) {
            deleteRewriteFile(tmp);
            return;
        }
        Path csv = config.getCsvFile().getAbsoluteFile().toPath();
        try {
            try {
                // EnumSet.copyOf would reject the empty mode of a 000 file
                Set<PosixFilePermission> mode = EnumSet.noneOf(PosixFilePermission.class);
                mode.addAll(Files.getPosixFilePermissions(csv));
                try {
                    Files.setAttribute(tmp.toPath(), "posix:group",
                            Files.getAttribute(csv, "posix:group"));
                } catch (IOException e) {
                    // not a member of the CSV's group: the copy keeps the process's group,
                    // which must not get the access the CSV grants to its own group
                    mode.removeAll(EnumSet.of(PosixFilePermission.GROUP_READ,
                            PosixFilePermission.GROUP_WRITE, PosixFilePermission.GROUP_EXECUTE));
                }
                try {
                    Files.setPosixFilePermissions(tmp.toPath(), mode);
                } catch (IOException e) {
                    // the owner of the copy can always chmod it on a POSIX file system;
                    // this fails only where the mount fixes the modes of every file
                    log.warn(e, "Could not copy the permissions of {0}: the rewritten file keeps"
                            + " the mode it was created with", csv);
                }
            } catch (UnsupportedOperationException e) {
                // not a POSIX file system: the copy inherits the directory's ACL
            }
            try {
                Files.move(tmp.toPath(), csv, StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp.toPath(), csv, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            deleteRewriteFile(tmp);
            throw new ConnectorIOException("Failed to replace " + csv + " with its rewritten copy", e);
        }
        syncDirectory(csv.getParent());
    }

    private static void deleteRewriteFile(File tmp) {
        if (!tmp.delete() && tmp.exists()) {
            log.warn("Could not delete {0}", tmp);
        }
    }

    /**
     * Makes the rename of the copy over the CSV durable. Best effort: not every
     * platform can open a directory (Windows can not), and the CSV is consistent
     * either way - the crash would only undo the operation. A directory can be
     * opened only as a {@link FileChannel}, whose force fails on a thread whose
     * interrupt flag is set, so the flag is cleared for the call and set again
     * afterwards.
     *
     * @return whether the directory was synced
     */
    static boolean syncDirectory(Path dir) {
        final boolean interrupted = Thread.interrupted();
        try (FileChannel channel = FileChannel.open(dir, StandardOpenOption.READ)) {
            channel.force(true);
            return true;
        } catch (IOException e) {
            log.ok(e, "Could not sync directory {0}", dir);
            return false;
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static void closeQuietly(Closeable closeable, String what) {
        if (closeable != null) {
            try {
                closeable.close();
            } catch (Exception e) {
                log.error(e, "Error closing file {0}", what);
            }
        }
    }

    private String getAttributeValue(Attribute attr) {
        return attr != null && attr.getValue() != null && attr.getValue().size() > 0
                ? (String) attr.getValue().get(0)
                : null;
    }

    private String getHeaderNameForAttrName(String attr) {
        if (attr.equals(Uid.NAME) || attr.equals(Name.NAME)) {
            return config.getHeaderUid();
        } else if (attr.equals("__PASSWORD__")) {
            return config.getHeaderPassword();
        }
        return attr;
    }

    private CellProcessor[] getProcessors(String[] header) {
        final CellProcessor[] processors = new CellProcessor[header.length];
        for (int i = 0; i < header.length; i++) {
            processors[i] = new OptionalTrim();
        }
        return processors;
    }

    private static class OptionalTrim extends CellProcessorAdaptor implements BoolCellProcessor, DateCellProcessor, DoubleCellProcessor,
            LongCellProcessor, StringCellProcessor {

        /**
         * Constructs a new <tt>OptionalTrim</tt> processor, which trims a String to ensure it has no surrounding
         * whitespace.
         */
        public OptionalTrim() {
            super();
        }

        /**
         * Constructs a new <tt>OptionalTrim</tt> processor, which trims a String to ensure it has no surrounding
         * whitespace then calls the next processor in the chain.
         *
         * @param next
         *            the next processor in the chain
         * @throws NullPointerException
         *             if next is null
         */
        public OptionalTrim(final StringCellProcessor next) {
            super(next);
        }

        /**
         * {@inheritDoc}
         */
        @Override
        public Object execute(final Object value, final CsvContext context) {
            Object result = value;
            if (value != null) {
                result = value.toString().trim();
            }
            return next.execute(result, context);
        }
    }
}
