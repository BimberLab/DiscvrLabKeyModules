package org.labkey.sequenceanalysis.run.analysis;

import org.apache.logging.log4j.Logger;
import org.json.JSONObject;
import org.labkey.api.pipeline.PipelineJobException;
import org.labkey.api.sequenceanalysis.model.AnalysisModel;
import org.labkey.api.sequenceanalysis.model.Readset;
import org.labkey.api.sequenceanalysis.pipeline.AbstractAnalysisStepProvider;
import org.labkey.api.sequenceanalysis.pipeline.AnalysisOutputImpl;
import org.labkey.api.sequenceanalysis.pipeline.AnalysisStep;
import org.labkey.api.sequenceanalysis.pipeline.CommandLineParam;
import org.labkey.api.sequenceanalysis.pipeline.PipelineContext;
import org.labkey.api.sequenceanalysis.pipeline.PipelineOutputTracker;
import org.labkey.api.sequenceanalysis.pipeline.PipelineStepProvider;
import org.labkey.api.sequenceanalysis.pipeline.ReferenceGenome;
import org.labkey.api.sequenceanalysis.pipeline.SequenceAnalysisJobSupport;
import org.labkey.api.sequenceanalysis.pipeline.SequencePipelineService;
import org.labkey.api.sequenceanalysis.pipeline.ToolParameterDescriptor;
import org.labkey.api.sequenceanalysis.run.AbstractCommandPipelineStep;
import org.labkey.api.sequenceanalysis.run.AbstractCommandWrapper;
import org.labkey.api.sequenceanalysis.run.DockerWrapper;
import org.labkey.api.util.FileUtil;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * User: bimber
 * Date: 7/3/2014
 * Time: 11:29 AM
 */
public class DeepVariantAnalysis extends AbstractCommandPipelineStep<DeepVariantAnalysis.DeepVariantWrapper> implements AnalysisStep
{
    public DeepVariantAnalysis(PipelineStepProvider<?> provider, PipelineContext ctx)
    {
        super(provider, ctx, new DeepVariantAnalysis.DeepVariantWrapper(ctx.getLogger()));
    }

    public static class Provider extends AbstractAnalysisStepProvider<DeepVariantAnalysis>
    {
        public Provider()
        {
            super("DeepVariantAnalysis", "DeepVariant", "DeepVariant", "This will run DeepVariant on the selected data to generate a gVCF.", getToolDescriptors(), null, null);
        }

        @Override
        public DeepVariantAnalysis create(PipelineContext ctx)
        {
            return new DeepVariantAnalysis(this, ctx);
        }
    }

    public static List<ToolParameterDescriptor> getToolDescriptors()
    {
        return Arrays.asList(
                ToolParameterDescriptor.create("modelType", "Model Type", "", "ldk-simplecombo", new JSONObject(){{
                    put("storeValues", "AUTO;WGS;WES;PACBIO;ONT_R104;HYBRID_PACBIO_ILLUMINA");
                    put("multiSelect", false);
                    put("allowBlank", false);
                }}, "AUTO"),
                ToolParameterDescriptor.createCommandLineParam(CommandLineParam.createSwitch("--haploid_contigs"), "haploidContigs", "Haploid Contigs", "", "textfield", new JSONObject(){{

                }}, "X,Y"),
                ToolParameterDescriptor.create("binVersion", "DeepVariant Version", "The version of DeepVariant to run, which is passed to their docker container", "textfield", new JSONObject(){{
                    put("allowBlank", false);
                }}, "1.10.0"),
                ToolParameterDescriptor.create("retainVcf", "Retain VCF", "If selected, the VCF with called genotypes will be retained", "checkbox", null, false),
                ToolParameterDescriptor.create("cpuBuffer", "CPU Buffer", "If provided, the docker process will reduce --num-shards by this value (it is otherwise limited by the job's CPU limit", "ldk-integerfield", null, 2)
        );
    }

    @Override
    public void init(SequenceAnalysisJobSupport support) throws PipelineJobException
    {
        String modelType = getProvider().getParameterByName("modelType").extractValue(getPipelineCtx().getJob(), getProvider(), getStepIdx(), String.class);
        if (modelType == null)
        {
            throw new PipelineJobException("Missing model type");
        }

        inferModelType(modelType, getPipelineCtx());
    }

    public static void inferModelType(String modelType, PipelineContext ctx) throws PipelineJobException
    {
        if ("AUTO".equals(modelType))
        {
            ctx.getLogger().info("Inferring model type by readset type:");
            if (ctx.getSequenceSupport().getCachedReadsets().size() != 1)
            {
                throw new PipelineJobException("Expected a single cached readset, found: " + ctx.getSequenceSupport().getCachedReadsets().size());
            }

            Readset rs = ctx.getSequenceSupport().getCachedReadsets().get(0);
            if ("ILLUMINA".equals(rs.getPlatform()))
            {
                switch (rs.getApplication())
                {
                    case "Whole Genome: Deep Coverage":
                        modelType = "WGS";
                        break;
                    case "Whole Genome: Light Coverage":
                        modelType = "WGS";
                        break;
                    case "Whole Exome":
                        modelType = "WES";
                        break;
                    default:
                        throw new IllegalArgumentException("Unknown application: " + rs.getApplication());
                }
            }
            else if ("PACBIO".equals(rs.getPlatform()))
            {
                modelType = "PACBIO";
            }

            if ("AUTO".equals(modelType))
            {
                throw new PipelineJobException("Unable to infer modelType for: " + rs.getName());
            }

            ctx.getSequenceSupport().cacheObject("modelType", modelType);
        }
    }

    @Override
    public Output performAnalysisPerSampleRemote(Readset rs, File inputBam, ReferenceGenome referenceGenome, File outputDir) throws PipelineJobException
    {
        AnalysisOutputImpl output = new AnalysisOutputImpl();
        output.addInput(inputBam, "Input BAM File");

        File outputFile = FileUtil.appendName(outputDir, FileUtil.getBaseName(inputBam) + ".g.vcf.gz");
        File idxFile = FileUtil.appendName(outputDir, FileUtil.getBaseName(inputBam) + ".g.vcf.gz.idx");

        String inferredModelType = getPipelineCtx().getSequenceSupport().getCachedObject("modelType", String.class);
        String modelType = inferredModelType == null ? getProvider().getParameterByName("modelType").extractValue(getPipelineCtx().getJob(), getProvider(), getStepIdx(), String.class) : inferredModelType;
        if (modelType == null)
        {
            throw new PipelineJobException("Missing model type");
        }

        List<String> args = new ArrayList<>(getClientCommandArgs());
        args.add("--model_type=" + modelType);

        String binVersion = getProvider().getParameterByName("binVersion").extractValue(getPipelineCtx().getJob(), getProvider(), getStepIdx(), String.class);
        if (binVersion == null)
        {
            throw new PipelineJobException("Missing binVersion");
        }

        boolean retainVcf = getProvider().getParameterByName("retainVcf").extractValue(getPipelineCtx().getJob(), getProvider(), getStepIdx(), Boolean.class, false);
        int cpuBuffer = getProvider().getParameterByName("cpuBuffer").extractValue(getPipelineCtx().getJob(), getProvider(), getStepIdx(), Integer.class, 0);

        getWrapper().setOutputDir(outputDir);
        getWrapper().setWorkingDir(outputDir);
        getWrapper().execute(inputBam, referenceGenome.getWorkingFastaFile(), outputFile, retainVcf, output, binVersion, args, getPipelineCtx(), cpuBuffer);

        output.addOutput(outputFile, "gVCF File");
        output.addSequenceOutput(outputFile, outputFile.getName(), "DeepVariant gVCF File", rs.getReadsetId(), null, referenceGenome.getGenomeId(), "DeepVariant Version: " + binVersion);
        if (idxFile.exists())
        {
            output.addOutput(idxFile, "VCF Index");
        }

        if (retainVcf)
        {
            File outputFileVcf = FileUtil.appendName(outputDir, FileUtil.getBaseName(inputBam) + ".vcf.gz");
            if (!outputFileVcf.exists())
            {
                throw new PipelineJobException("Missing expected file: " + outputFileVcf.getPath());
            }

            output.addSequenceOutput(outputFile, outputFileVcf.getName(), "DeepVariant VCF File", rs.getReadsetId(), null, referenceGenome.getGenomeId(), "DeepVariant Version: " + binVersion);
        }

        return output;
    }

    @Override
    public Output performAnalysisPerSampleLocal(AnalysisModel model, File inputBam, File referenceFasta, File outDir) throws PipelineJobException
    {
        return null;
    }

    public static class DeepVariantWrapper extends AbstractCommandWrapper
    {
        public DeepVariantWrapper(Logger logger)
        {
            super(logger);
        }

        public void execute(File inputBam, File refFasta, File outputGvcf, boolean retainVcf, PipelineOutputTracker tracker, String binVersion, List<String> extraArgs, PipelineContext ctx, int cpuBuffer) throws PipelineJobException
        {
            File outputVcf = new File(outputGvcf.getPath().replaceAll(".g.vcf", ".vcf"));
            if (!retainVcf)
            {
                tracker.addIntermediateFile(outputVcf);
                tracker.addIntermediateFile(new File(outputVcf.getPath() + ".tbi"));
            }

            List<File> inputFiles = new ArrayList<>();

            inputFiles.add(inputBam);
            inputFiles.add(refFasta);

            List<String> bashArgs = new ArrayList<>(Arrays.asList("/opt/deepvariant/bin/run_deepvariant"));
            bashArgs.add("--make_examples_extra_args='normalize_reads=true'");

            // NOTE: consider this:
            //bashArgs.add("--call_variants_extra_args='writer_threads=" + writerThreads + "'");
            bashArgs.add("--ref=" + refFasta.getPath());
            bashArgs.add("--reads=" + inputBam.getPath());
            bashArgs.add("--output_gvcf=" + outputGvcf.getPath());
            bashArgs.add("--output_vcf=" + outputVcf.getPath());
            Integer maxThreads = SequencePipelineService.get().getMaxThreads(getLogger());
            if (maxThreads != null)
            {
                if (cpuBuffer > 0)
                {
                    getLogger().debug("Reducing maxThreads based on cpuBuffer, by: " + cpuBuffer);
                }

                int effectiveMaxThreads = maxThreads - cpuBuffer;
                if (effectiveMaxThreads < 1)
                {
                    throw new PipelineJobException("The combination of maxThreads (" + maxThreads + ") and cpuBuffer (" + cpuBuffer + ") resulted in a negative value");
                }

                bashArgs.add("--num_shards=" + effectiveMaxThreads);
            }

            if (extraArgs != null)
            {
                bashArgs.addAll(extraArgs);
            }

            DockerWrapper wrapper = new DockerWrapper("google/deepvariant:" + binVersion, ctx.getLogger(), ctx);
            wrapper.setEntryPoint("/bin/bash");
            // NOTE: this is designed to avoid errors in make_examples, where the subprocesses use all cores on the node:
            wrapper.addToDockerEnvironment("OPENBLAS_NUM_THREADS", "1");
            wrapper.addToDockerEnvironment("OMP_NUM_THREADS", "1");
            wrapper.addToDockerEnvironment("MKL_NUM_THREADS", "1");
            wrapper.addToDockerEnvironment("TF_NUM_INTEROP_THREADS", "1");
            wrapper.addToDockerEnvironment("TF_NUM_INTRAOP_THREADS", "1");
            wrapper.addToDockerEnvironment("XLA_FLAGS", "--xla_cpu_multi_thread_eigen=false");

            File tmpDir = FileUtil.appendName(ctx.getWorkingDirectory(), "deepvariant.tmpDir");
            tracker.addIntermediateFile(tmpDir);
            wrapper.addToDockerEnvironment("TMPDIR", tmpDir.getPath());

            bashArgs.add("--intermediate_results_dir=" + tmpDir.getPath());
            
            wrapper.executeWithDocker(bashArgs, ctx.getWorkingDirectory(), tracker, inputFiles);

            if (!outputGvcf.exists())
            {
                throw new PipelineJobException("File not found: " + outputGvcf.getPath());
            }

            File idxFile = new File(outputGvcf.getPath() + ".tbi");
            if (!idxFile.exists())
            {
                throw new PipelineJobException("Missing index: " + idxFile.getPath());
            }
        }
    }
}
