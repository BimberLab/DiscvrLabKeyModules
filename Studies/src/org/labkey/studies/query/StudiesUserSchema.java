package org.labkey.studies.query;

import org.apache.logging.log4j.Logger;
import org.labkey.api.collections.CaseInsensitiveHashMap;
import org.labkey.api.collections.CaseInsensitiveTreeSet;
import org.labkey.api.data.AbstractTableInfo;
import org.labkey.api.data.Container;
import org.labkey.api.data.ContainerFilter;
import org.labkey.api.data.DbSchema;
import org.labkey.api.data.JdbcType;
import org.labkey.api.data.MutableColumnInfo;
import org.labkey.api.data.SQLFragment;
import org.labkey.api.data.SchemaTableInfo;
import org.labkey.api.data.SimpleFilter;
import org.labkey.api.data.TableInfo;
import org.labkey.api.data.TableSelector;
import org.labkey.api.ldk.table.ContainerScopedTable;
import org.labkey.api.ldk.table.CustomPermissionsTable;
import org.labkey.api.query.ExprColumn;
import org.labkey.api.query.FieldKey;
import org.labkey.api.query.QueryDefinition;
import org.labkey.api.query.QueryException;
import org.labkey.api.query.QueryService;
import org.labkey.api.query.SimpleUserSchema;
import org.labkey.api.query.UserSchema;
import org.labkey.api.security.User;
import org.labkey.api.security.permissions.DeletePermission;
import org.labkey.api.security.permissions.InsertPermission;
import org.labkey.api.security.permissions.ReadPermission;
import org.labkey.api.security.permissions.UpdatePermission;
import org.labkey.api.studies.StudiesService;
import org.labkey.api.studies.security.StudiesDataAdminPermission;
import org.labkey.api.study.StudyService;
import org.labkey.api.util.logging.LogHelper;
import org.labkey.studies.StudiesSchema;
import org.labkey.studies.StudiesServiceImpl;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static org.labkey.studies.StudiesSchema.TABLE_ANCHOR_EVENTS;
import static org.labkey.studies.StudiesSchema.TABLE_COHORTS;
import static org.labkey.studies.StudiesSchema.TABLE_EXPECTED_TIMEPOINTS;
import static org.labkey.studies.StudiesSchema.TABLE_STUDIES;
import static org.labkey.studies.StudiesSchema.TABLE_TIMEPOINT_TO_DATE;
import static org.labkey.studies.query.LookupSetsManager.TABLE_LOOKUPS;
import static org.labkey.studies.query.LookupSetsManager.TABLE_LOOKUP_SETS;

public class StudiesUserSchema extends SimpleUserSchema
{
    private static final Logger _log = LogHelper.getLogger(StudiesUserSchema.class, "Messages related to Studies Service");
    private static final String TABLE_EVENT_TYPES = "studyEventTypes";
    public static final String TABLE_ASSIGNMENT_BY_STUDY = "assignmentByStudy";
    public static final String TABLE_ASSIGNMENT_BY_STUDY_USING_ID = "assignmentByStudyUsingId";

    public StudiesUserSchema(User user, Container container, DbSchema dbschema)
    {
        super(StudiesSchema.NAME, "", user, container, dbschema);
    }

    @Override
    public Set<String> getTableNames()
    {
        Set<String> available = new CaseInsensitiveTreeSet(super.getTableNames());
        available.add(TABLE_EVENT_TYPES);
        available.addAll(getPropertySetNames().keySet());

        if (StudiesServiceImpl.get().hasAssignmentDataset(getContainer()))
        {
            available.add(TABLE_ASSIGNMENT_BY_STUDY);
            available.add(TABLE_ASSIGNMENT_BY_STUDY_USING_ID);
        }

        return Collections.unmodifiableSet(available);
    }

    @Override
    public Set<String> getVisibleTableNames()
    {
        return getTableNames();
    }

    private Container getTargetContainer()
    {
        return getContainer().isWorkbookOrTab() ? getContainer().getParent() : getContainer();
    }

    public static void repopulateCaches(User u, Container c)
    {
        DbSchema schema = StudiesSchema.getInstance().getSchema();
        StudiesUserSchema us = new StudiesUserSchema(u, c, schema);

        LookupSetsManager.get().getCache().clear();
        us.getPropertySetNames();
    }

    private Map<String, Map<String, Object>> getPropertySetNames()
    {
        Map<String, Map<String, Object>> nameMap = (Map<String, Map<String, Object>>) LookupSetsManager.get().getCache().get(LookupSetTable.getCacheKey(getTargetContainer()));
        if (nameMap != null)
        {
            return nameMap;
        }

        _log.debug("Populating lookup tables in StudiesUserSchema.getPropertySetNames() for container: " + getTargetContainer().getName());
        nameMap = new CaseInsensitiveHashMap<>();

        TableSelector ts = new TableSelector(_dbSchema.getTable(TABLE_LOOKUP_SETS), new SimpleFilter(FieldKey.fromString("container"), getTargetContainer().getId()), null);
        Map<String, Object>[] rows = ts.getMapArray();
        if (rows.length > 0)
        {
            Set<String> existing = super.getTableNames();
            for (Map<String, Object> row : rows)
            {
                String setname = (String)row.get("setname");
                if (setname != null && !existing.contains(setname))
                    nameMap.put(setname, row);
            }
        }

        nameMap = Collections.unmodifiableMap(nameMap);
        LookupSetsManager.get().getCache().put(LookupSetTable.getCacheKey(getTargetContainer()), nameMap);

        return nameMap;
    }

    @Override
    public TableInfo createTable(String name, ContainerFilter cf)
    {
        if (TABLE_LOOKUP_SETS.equalsIgnoreCase(name))
        {
            ContainerScopedTable<SimpleUserSchema> ret = new LookupSetsTable<>(this, createSourceTable(name), cf, "setname");
            ret.addPermissionMapping(InsertPermission.class, StudiesDataAdminPermission.class);
            ret.addPermissionMapping(UpdatePermission.class, StudiesDataAdminPermission.class);
            ret.addPermissionMapping(DeletePermission.class, StudiesDataAdminPermission.class);
            return ret.init();
        }
        else if (TABLE_LOOKUPS.equalsIgnoreCase(name))
        {
            CustomPermissionsTable<SimpleUserSchema> ret = new CustomPermissionsTable<>(this, createSourceTable(name), cf);
            ret.addPermissionMapping(InsertPermission.class, StudiesDataAdminPermission.class);
            ret.addPermissionMapping(UpdatePermission.class, StudiesDataAdminPermission.class);
            ret.addPermissionMapping(DeletePermission.class, StudiesDataAdminPermission.class);
            ret.addPermissionMapping(ReadPermission.class, StudiesDataAdminPermission.class);
            return ret.init();
        }
        else if (TABLE_STUDIES.equalsIgnoreCase(name))
        {
            return createStudiesTable(name, cf);
        }
        else if (TABLE_COHORTS.equalsIgnoreCase(name))
        {
            return createCohortsTable(name, cf);
        }
        else if (TABLE_ANCHOR_EVENTS.equalsIgnoreCase(name))
        {
            return createStudyDesignTable(name, cf, true);
        }
        else if (TABLE_EXPECTED_TIMEPOINTS.equalsIgnoreCase(name))
        {
            return createStudyDesignTable(name, cf, true);
        }
        else if (TABLE_TIMEPOINT_TO_DATE.equalsIgnoreCase(name))
        {
            return createStudyDesignTable(name, cf, true);
        }
        else if (TABLE_EVENT_TYPES.equalsIgnoreCase(name))
        {
            return createEventTypesTable(getContainer());
        }
        else if (TABLE_ASSIGNMENT_BY_STUDY.equalsIgnoreCase(name))
        {
            return createAssignmentByStudyTable(getContainer());
        }
        else if (TABLE_ASSIGNMENT_BY_STUDY_USING_ID.equalsIgnoreCase(name))
        {
            return createAssignmentByStudyTableUsingId(getContainer());
        }

        //try to find it in propertySets
        Map<String, Map<String, Object>> nameMap = getPropertySetNames();
        if (nameMap.containsKey(name))
            return createForPropertySet(this, cf, name, nameMap.get(name));

        return super.createTable(name, cf);
    }

    private TableInfo createCohortsTable(String name, ContainerFilter cf)
    {
        CustomPermissionsTable<?> ret = createStudyDesignTable(name, cf, true);

        SQLFragment lastTerm = ret.getSqlDialect().concatenate(new SQLFragment("'Cohort-'"), new SQLFragment("CAST(" + ExprColumn.STR_TABLE_ALIAS + ".rowId AS VARCHAR)"));
        SQLFragment sql2 = new SQLFragment("coalesce(" + ExprColumn.STR_TABLE_ALIAS + ".label, " + ExprColumn.STR_TABLE_ALIAS + ".cohortName, ").append(lastTerm).append(new SQLFragment(")"));
        ExprColumn col2 = new ExprColumn(ret, "labelOrName", sql2, JdbcType.VARCHAR, ret.getColumn("cohortName"), ret.getColumn("label"));
        col2.setLabel("Cohort Name");
        col2.setHidden(true);
        col2.setDescription("This column lists the cohort label, and the name if label is blank");
        ret.addColumn(col2);

        SQLFragment coalesce = new SQLFragment("coalesce(" + ExprColumn.STR_TABLE_ALIAS + ".label, " + ExprColumn.STR_TABLE_ALIAS + ".cohortName)");
        SQLFragment select = new SQLFragment("(SELECT studyName FROM " + StudiesSchema.NAME).append(".").append(TABLE_STUDIES).append(" s WHERE s.rowId = ").append(ExprColumn.STR_TABLE_ALIAS).append(".studyId)");
        SQLFragment sql3 = ret.getSqlDialect().concatenate(select, new SQLFragment("': '"), coalesce);
        ExprColumn col3 = new ExprColumn(ret, "studyAndCohort", sql3, JdbcType.VARCHAR, ret.getColumn("cohortName"), ret.getColumn("label"), ret.getColumn("rowId"));
        col3.setLabel("Study/Cohort");
        col3.setHidden(true);
        col3.setDescription("This column lists the study ID and cohort label");
        ret.addColumn(col3);

        return ret;
    }

    private TableInfo createStudiesTable(String name, ContainerFilter cf)
    {
        CustomPermissionsTable<?> ret = createStudyDesignTable(name, cf, false);

        final String chr = ret.getSqlDialect().isPostgreSQL() ? "chr" : "char";
        SQLFragment sql1 = new SQLFragment("(SELECT ").append(ret.getSqlDialect().getGroupConcat(new SQLFragment("coalesce(c.label, c.cohortName)"), true, true, new SQLFragment(chr + "(10)"))).append(" as expr FROM " + StudiesSchema.NAME + "." + TABLE_COHORTS + " c WHERE c.studyId = " + ExprColumn.STR_TABLE_ALIAS + ".rowId)");
        ExprColumn col1 = new ExprColumn(ret, "cohorts", sql1, JdbcType.VARCHAR, ret.getColumn("rowid"));
        col1.setLabel("Cohort(s)");
        col1.setDescription("This column lists the cohort labels for this study");

        ret.addColumn(col1);

        SQLFragment sql2 = new SQLFragment("coalesce(" + ExprColumn.STR_TABLE_ALIAS + ".label, " + ExprColumn.STR_TABLE_ALIAS + ".studyName)");
        ExprColumn col2 = new ExprColumn(ret, "labelOrName", sql2, JdbcType.VARCHAR, ret.getColumn("studyName"), ret.getColumn("label"));
        col2.setLabel("Study Name");
        col2.setHidden(true);
        col2.setDescription("This column lists the study label, and the name if label is blank");

        ret.addColumn(col2);

        return ret;
    }

    private CustomPermissionsTable<?> createStudyDesignTable(String name, ContainerFilter cf, boolean addTriggers)
    {
        CustomPermissionsTable<SimpleUserSchema> ret = new CustomPermissionsTable<>(this, createSourceTable(name), cf);
        ret.addPermissionMapping(InsertPermission.class, StudiesDataAdminPermission.class);
        ret.addPermissionMapping(UpdatePermission.class, StudiesDataAdminPermission.class);
        ret.addPermissionMapping(DeletePermission.class, StudiesDataAdminPermission.class);

        if (addTriggers)
        {
            ret.addTriggerFactory(new StudiesTriggerFactory());
        }

        return ret.init();
    }

    private LookupSetTable createForPropertySet(StudiesUserSchema us, ContainerFilter cf, String setName, Map<String, Object> map)
    {
        SchemaTableInfo table = _dbSchema.getTable(TABLE_LOOKUPS);
        LookupSetTable ret = new LookupSetTable(us, table, cf, setName, map);
        ret.addPermissionMapping(InsertPermission.class, StudiesDataAdminPermission.class);
        ret.addPermissionMapping(UpdatePermission.class, StudiesDataAdminPermission.class);
        ret.addPermissionMapping(DeletePermission.class, StudiesDataAdminPermission.class);
        return ret.init();
    }

    private TableInfo createAssignmentByStudyTable(Container c)
    {
        if (!StudiesServiceImpl.get().hasAssignmentDataset(c))
        {
            return null;
        }

        final String subjectSelectName = Objects.requireNonNull(StudyService.get()).getSubjectColumnName(getTargetContainer());
        QueryDefinition qd = createQueryDef(TABLE_ASSIGNMENT_BY_STUDY);
        qd.setSql(getAssignmentPivotSql(subjectSelectName));

        List<QueryException> errors = new ArrayList<>();
        TableInfo ti = qd.getTable(errors, true);
        if (!errors.isEmpty()){
            _log.error("Problem creating: " + TABLE_ASSIGNMENT_BY_STUDY);
            for (QueryException e : errors)
            {
                _log.error(e.getMessage(), e);
            }
        }

        if (ti != null)
        {
            MutableColumnInfo col = (MutableColumnInfo) ti.getColumn(subjectSelectName);
            col.setKeyField(true);
            col.setHidden(true);

            ((MutableColumnInfo)ti.getColumn("lastStartDate")).setLabel("Most Recent Assignment Date");
            if (ti instanceof AbstractTableInfo ati)
            {
                ati.setTitle("Assignment By Study");
            }
        }

        return ti;
    }

    private TableInfo createAssignmentByStudyTableUsingId(Container c)
    {
        if (!StudiesServiceImpl.get().hasAssignmentDataset(c))
        {
            return null;
        }

        final String subjectSelectName = Objects.requireNonNull(StudyService.get()).getSubjectColumnName(getTargetContainer());
        QueryDefinition qd = createQueryDef(TABLE_ASSIGNMENT_BY_STUDY_USING_ID);
        qd.setSql(getAssignmentPivotSqlUsingStudyId(subjectSelectName));

        List<QueryException> errors = new ArrayList<>();
        TableInfo ti = qd.getTable(errors, true);
        if (!errors.isEmpty()){
            _log.error("Problem creating: " + TABLE_ASSIGNMENT_BY_STUDY_USING_ID);
            for (QueryException e : errors)
            {
                _log.error(e.getMessage(), e);
            }
        }

        if (ti != null)
        {
            MutableColumnInfo col = (MutableColumnInfo) ti.getColumn(subjectSelectName);
            col.setKeyField(true);
            col.setHidden(true);

            ((MutableColumnInfo)ti.getColumn("lastStartDate")).setLabel("Most Recent Assignment Date");
            if (ti instanceof AbstractTableInfo ati)
            {
                ati.setTitle("Assignment By Study (By Study ID)");
            }
        }

        return ti;
    }

    private String getAssignmentPivotSqlUsingStudyId(final String subjectSelectName)
    {
        return "SELECT\n" +
                "p." + subjectSelectName + ",\n" +
                "p.cohortId.studyId as studyId,\n" +
                "max(p.date) as lastStartDate\n" +
                "FROM \"" + getTargetContainer().getPath() + "\".study.assignment p\n" +
                "WHERE p.cohortId IS NOT NULL\n" +
                "GROUP BY p." + subjectSelectName + ", p.cohortId.studyId\n" +
                "PIVOT lastStartDate by studyId IN (select distinct s.rowId from studies.studies s)";
    }

    private String getAssignmentPivotSql(final String subjectSelectName)
    {
        return "SELECT\n" +
                "p." + subjectSelectName + ",\n" +
                "p.study,\n" +
                "max(p.date) as lastStartDate\n" +
                "FROM \"" + getTargetContainer().getPath() + "\".study.assignment p\n" +
                "GROUP BY p." + subjectSelectName + ", p.study\n" +
                "PIVOT lastStartDate by study IN (select distinct studyName from studies.studies)";
    }

    private QueryDefinition createQueryDef(String queryName)
    {
        if (!getContainer().isWorkbook())
        {
            return QueryService.get().createQueryDef(getUser(), getContainer(), this, queryName);
        }

        // The rationale is that if we are querying from a workbook, preferentially translate to the parent US
        // However, there are situations like workbook-scoped lists, where that query might not exist on the parent
        UserSchema parentUserSchema = QueryService.get().getUserSchema(getUser(), getContainer().getParent(), getSchemaPath());
        assert parentUserSchema != null;

        if (parentUserSchema.getTableNames().contains(queryName))
        {
            return QueryService.get().createQueryDef(parentUserSchema.getUser(), parentUserSchema.getContainer(), parentUserSchema, queryName);
        }
        else
        {
            return QueryService.get().createQueryDef(getUser(), getContainer(), this, queryName);
        }
    }

    private TableInfo createEventTypesTable(Container container)
    {
        StringBuilder sql = new StringBuilder("SELECT * FROM (");
        final int startLength = sql.length();
        StudiesService.get().getEventProviders(container).forEach(ep -> {
            if (sql.length() > startLength)
            {
                sql.append("UNION ALL\n");
            }

            sql.append("SELECT ").
                    append("'").append(ep.getName()).append("' AS name, ").
                    append("'").append(ep.getLabel()).append("' AS label, ").
                    append("'").append(ep.getDescription()).append("' AS description\n");
        });

        sql.append(") x");

        QueryDefinition qd = QueryService.get().createQueryDef(getUser(), getContainer(), this, TABLE_EVENT_TYPES);
        qd.setSql(sql.toString());

        List<QueryException> errors = new ArrayList<>();
        TableInfo ti = qd.getTable(errors, true);
        if (!errors.isEmpty())
        {
            _log.error("Problem with studyEventTypes query");
            for (QueryException e : errors)
            {
                _log.error(e.getMessage());
            }
        }

        if (ti instanceof AbstractTableInfo ati)
        {
            ati.setTitle("Study Event Types");
            ati.getMutableColumn("name").setLabel("Name");
            ati.getMutableColumn("label").setLabel("Label");
            ati.getMutableColumn("description").setLabel("Description");
        }

        return ti;
    }


}
