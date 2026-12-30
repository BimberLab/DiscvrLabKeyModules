Ext4.define('Laboratory.panel.StudiesFilterType', {
    extend: 'LDK.panel.AbstractFilterType',
    alias: 'widget.studies-filtertype',

    statics: {
        filterName: 'study',
        label: 'Studies'
    },

    initComponent: function(){
        this.items = this.getItems();

        this.callParent();
    },

    getItems: function(){
        var ctx = this.filterContext;
        var toAdd = [];

        toAdd.push({
            width: 200,
            html: 'Choose Study:',
            style: 'margin-bottom:10px'
        });

        toAdd.push({
            xtype: 'panel',
            items: [{
                xtype: 'combo',
                width: 265,
                itemId: 'studyField',
                displayField: 'studyName',
                valueField: 'nameAndRowId',
                multiSelect: false,
                forceSelection: true,
                triggerAction: 'all',
                queryMode: 'local',
                store: {
                    type: 'labkey-store',
                    schemaName: 'studies',
                    queryName: 'studies',
                    columns: 'studyName,rowid',
                    autoLoad: true,
                    listeners: {
                        scope: this,
                        load: function(store) {
                            store.each(function(rec){
                                rec.set('nameAndRowId', rec.get('rowid') + '<>' + rec.get('studyName'));
                            }, this)
                        }
                    }
                },
                value: Ext4.isArray(ctx.studies) ? ctx.studies.join(';') : ctx.studies
            }]
        });

        return toAdd;
    },

    getFilters: function(){
        return {
            studies: this.getStudies()
        }
    },

    getFilterArray: function(tab){
        var filterArray = {
            removable: [],
            nonRemovable: []
        };

        if (this.reportQCStates?.length) {
            filterArray.nonRemovable.push(LABKEY.Filter.create('qcstate/label', this.reportQCStates, LABKEY.Filter.Types.EQUALS_ONE_OF));
        }

        var filters = this.getFilters();
        var report = tab.report;
        var studyFieldName = report.additionalFieldKeys?.studyAssignmentFieldKey;
        if (!studyFieldName){
            LDK.Utils.logToServer({
                message: 'A TabbedReport is attempting to load a study filter when it should have been stopped upstream',
                level: 'ERROR',
                includeContext: true
            });

            return filterArray;
        }

        var rowIdAndStudy = filters.studies[0];
        LDK.Assert.assertNotEmpty('rowIdAndStudy was empty in StudiesFilterType: ' + rowIdAndStudy, rowIdAndStudy)

        rowIdAndStudy = rowIdAndStudy?.split('<>')[0]
        const projectFieldName = 'studyAssignmentById/' + rowIdAndStudy + '::lastStartDate';
        filterArray.nonRemovable.push(LABKEY.Filter.create(projectFieldName, null, LABKEY.Filter.Types.NONBLANK));

        return filterArray;
    },

    isValid: function(){
        var val = this.down('#studyField').getValue();
        if (!val) {
            return false;
        }

        return true;
    },

    getFilterInvalidMessage: function(){
        return 'Error: Must choose a study';
    },

    validateReportForFilterType: function(report){
        if (!report.additionalFieldKeys?.studyAssignmentFieldKey){
            return 'This report cannot be used with the selected filter type, because the report does not contain a field with study assignment information';
        }

        return null;
    },

    getTitle: function(){
        var studies = this.getStudies();
        if (studies && studies.length){
            return studies.map(val => {
                return val.split('<>')[1]
            }).join(', ');
        }

        return '';
    },

    getStudies: function(){
        var studyIds = this.down('#studyField').getValue();
        if (studyIds && !Ext4.isArray(studyIds)) {
            studyIds = [studyIds];
        }

        if (studyIds && studyIds.length > 0){
            studyIds = Ext4.unique(studyIds);
            studyIds.sort();
        }

        return studyIds;
    }
});