package com.nawiri.rentpesa.engine.serviceimpl;

import com.nawiri.rentpesa.engine.entity.*;
import com.nawiri.rentpesa.engine.exception.EntityExistsException;
import com.nawiri.rentpesa.engine.exception.BadRequestException;
import com.nawiri.rentpesa.engine.repository.*;
import com.nawiri.rentpesa.engine.service.LipaMdogoService;
import jakarta.persistence.EntityNotFoundException;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class LipaMdogoServiceImpl implements LipaMdogoService {
    private final LipaMdogoRepository lipaMdogoRepository;
    private final UserRepository userRepository;

    @Value("${upload.path}")
    private String UPLOAD_PATH;

    /**
     * A credit application carries a national ID or a payslip. Those are kept
     * out of the directory the media route publishes, so a document cannot be
     * fetched by anyone who learns its filename.
     */
    @Value("${upload.private-path:./private-uploads}")
    private String PRIVATE_UPLOAD_PATH;


    @Override
    public List<LipaMdogo> findAll() {
        return lipaMdogoRepository.findAll();
    }

    @Override
    public LipaMdogo findByPhone(String phone) {
        return lipaMdogoRepository.findByPhone(normalizeKenyanPhone(phone));
    }

    @Override
    @Transactional
    public LipaMdogo approveReject(int id, int status) {
        Optional<LipaMdogo> lipaMdogo = lipaMdogoRepository.findById(id);
        if (lipaMdogo.isEmpty()){
            throw new EntityNotFoundException("The entity does not exist");
        }

        // 1 under review, 2 approved, 3 rejected. Any other number left the
        // customer's plan in a state no screen knows how to show.
        if (status < 1 || status > 3) {
            throw new BadRequestException("Unknown Lipa Mdogo Mdogo status");
        }
        LipaMdogo lipaMdogo1 = lipaMdogo.get();
        lipaMdogo1.setStatus(status);
        LipaMdogo lipaMdogo2 = lipaMdogoRepository.save(lipaMdogo1);

        User user = userRepository.findByPhone(lipaMdogo1.getPhone());
        if (user != null){
            user.setLipamdogomdogo(status);
            userRepository.save(user);
        }
        return lipaMdogo2;
    }

    @Override
    public Page<LipaMdogo> findAll(Pageable pageable) {
        return lipaMdogoRepository.findAll(pageable);
    }

    @Override
    public Page<LipaMdogo> findItem(String search, Pageable pageable) {
        return lipaMdogoRepository.findByNameIgnoreCase(search, pageable);
    }

    @Override
    @Transactional
    public LipaMdogo save(String name, String phone, String placeofwork, String residence, String refereephone, String institution, MultipartFile file) {
        String customerPhone = normalizeKenyanPhone(phone);
        String refereePhone = normalizeKenyanPhone(refereephone);
        if (clean(name).isEmpty() || clean(placeofwork).isEmpty() || clean(residence).isEmpty() || clean(institution).isEmpty()) {
            throw new BadRequestException("Complete all application details");
        }
        validateApplicationFile(file);
        LipaMdogo lipaMdogo = lipaMdogoRepository.findByPhone(customerPhone);
        if (lipaMdogo != null){
            if (lipaMdogo.getStatus() == 2){
                throw new EntityExistsException("Your lipa mdogo mdogo subscription is active");
            } else if (lipaMdogo.getStatus() == 3){
                throw new EntityExistsException("Your lipa mdogo mdogo request was rejected, please contact support team for more information");
            } else {
                throw new EntityExistsException("You have already subscribed for lipa mdogo mdogo, we are reviewing your application");
            }

        }

        try {
            // The extension comes from what the file actually is, never from the
            // name it arrived with, so nothing lands on disk called .php or .jsp.
            String extension = "." + com.nawiri.rentpesa.engine.utils.UploadedFileType.extensionFor(file);
            String storedName = "application_" + UUID.randomUUID() + extension;
            Path uploadDirectory = Paths.get(PRIVATE_UPLOAD_PATH).toAbsolutePath().normalize();
            Files.createDirectories(uploadDirectory);
            Path path = uploadDirectory.resolve(storedName).normalize();
            if (!path.startsWith(uploadDirectory)) {
                throw new BadRequestException("The document filename is invalid");
            }
            Files.write(path, file.getBytes());

            LipaMdogo lipaMdogo1 = LipaMdogo.builder().
                    name(name.trim()).
                    phone(customerPhone).
                    placeofwork(placeofwork.trim()).
                    residence(residence.trim()).
                    refereephone(refereePhone).
                    institution(institution.trim()).
                    file(storedName).
                    datecreated(new Date()).
                    status(1).
                    build();
            LipaMdogo save = lipaMdogoRepository.save(lipaMdogo1);

            User user = userRepository.findByPhone(customerPhone);
            if (user != null){
                user.setLipamdogomdogo(1);
                userRepository.save(user);
            }
            return save;
        } catch (IOException e) {
            log.error("Could not store a Lipa Mdogo document", e);
            throw new BadRequestException("Your document could not be saved. Please try again.");
        }
    }

    private String normalizeKenyanPhone(String phone) {
        if (phone == null) {
            throw new BadRequestException("A phone number is required");
        }
        String digits = phone.replaceAll("[^0-9]", "");
        if (digits.matches("0[17]\\d{8}")) return "254" + digits.substring(1);
        if (digits.matches("[17]\\d{8}")) return "254" + digits;
        if (digits.matches("254[17]\\d{8}")) return digits;
        throw new BadRequestException("Enter a valid Kenyan mobile number");
    }

    /**
     * The Content-Type on the request is chosen by the uploader, so it proves
     * nothing: a php script announced as image/png used to sail through. The
     * bytes decide instead.
     */
    private void validateApplicationFile(MultipartFile file) {
        if (file == null || file.isEmpty() || file.getSize() > 2_000_000) {
            throw new BadRequestException("Attach a document smaller than 2 MB");
        }
        if (com.nawiri.rentpesa.engine.utils.UploadedFileType.extensionFor(file) == null) {
            throw new BadRequestException("Attach a PDF or image document");
        }
    }

    private String clean(String value) {
        return value == null ? "" : value.trim();
    }
}
